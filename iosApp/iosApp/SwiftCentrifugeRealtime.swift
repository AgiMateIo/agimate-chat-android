import Foundation
import Shared
import SwiftCentrifuge

/// Фабрика Swift-моста realtime для `IosPlatformDeps`: создаёт новый транспорт на каждый
/// `IosRealtimeTransport` из общего кода.
final class SwiftCentrifugeRealtimeFactory: NSObject, IosRealtimeBridgeFactory {
    func create() -> IosRealtimeBridge {
        SwiftCentrifugeRealtimeTransport()
    }
}

/**
 * Не-suspend фасад `IosRealtimeBridge` поверх `centrifuge-swift`.
 *
 * Kotlin-контракт не знает `CentrifugeClient`, поэтому события, коды и флаги переводятся 1:1,
 * а потоки колбэков не переключаются (как `centrifuge-java` на Android/desktop): делегаты
 * Centrifuge приходят на его внутренней serial queue, и блокировать её нельзя. `close()`
 * обязателен при выходе из аккаунта: без `disconnect()` таймеры и очередь клиента продолжают
 * жить и держат подписки.
 */
final class SwiftCentrifugeRealtimeTransport: NSObject, IosRealtimeBridge, CentrifugeClientDelegate {
    private let lock = NSLock()
    private var client: CentrifugeClient?
    private var listener: IosRealtimeNativeConnectionListener?
    private var subscriptions: [String: SwiftCentrifugeSubscription] = [:]

    func connect(
        wsUrl: String,
        token: String,
        tokenRequester: IosRealtimeTokenRequester,
        listener: IosRealtimeNativeConnectionListener
    ) {
        let config = CentrifugeClientConfig(
            token: token,
            tokenGetter: { [weak self] _, completion in
                guard let self else {
                    completion(.failure(Self.tokenError("realtime transport released")))
                    return
                }
                self.requestToken(requester: tokenRequester, completion: completion)
            }
        )
        let created = CentrifugeClient(endpoint: wsUrl, config: config, delegate: self)
        lock.lock()
        client = created
        self.listener = listener
        lock.unlock()
        created.connect()
    }

    /// Запрос токена не блокирует поток Centrifuge: Kotlin-адаптер отвечает в callback,
    /// когда провайдер завершится (или сразу, если область уже отменена).
    private func requestToken(
        requester: IosRealtimeTokenRequester,
        completion: @escaping (Result<String, Error>) -> Void
    ) {
        requester.requestToken { newToken, errorMessage in
            if let newToken, !newToken.isEmpty {
                completion(.success(newToken))
            } else {
                completion(.failure(Self.tokenError(errorMessage)))
            }
        }
    }

    func createSubscription(
        channel: String,
        positioned: Bool,
        recoverable: Bool,
        token: String?,
        tokenRequester: IosRealtimeTokenRequester,
        listener: IosRealtimeNativeSubscriptionListener
    ) -> IosRealtimeNativeSubscription {
        let wrapper = SwiftCentrifugeSubscription(
            transport: self,
            channel: channel,
            listener: listener
        )
        let config = CentrifugeSubscriptionConfig(
            token: token ?? "",
            positioned: positioned,
            recoverable: recoverable,
            tokenGetter: { _, completion in
                tokenRequester.requestToken { issued, errorMessage in
                    if let issued, !issued.isEmpty {
                        completion(.success(issued))
                    } else {
                        completion(.failure(Self.tokenError(errorMessage)))
                    }
                }
            }
        )
        lock.lock()
        let current = client
        lock.unlock()
        guard let current else {
            wrapper.markFailed("realtime transport is not connected")
            return wrapper
        }
        do {
            let subscription = try current.newSubscription(
                channel: channel,
                delegate: wrapper,
                config: config
            )
            lock.lock()
            let stillCurrent = client === current
            if stillCurrent {
                wrapper.attach(subscription)
                subscriptions[channel] = wrapper
            }
            lock.unlock()
            if !stillCurrent {
                // Транспорт закрыли или переподключили, пока создавалась подписка: в реестр
                // её не кладём и снимаем со старого клиента, чтобы она не осталась живой.
                current.removeSubscription(subscription)
                wrapper.markFailed("realtime transport is closed")
            }
            return wrapper
        } catch {
            // Kotlin-интерфейс не throws: ошибка создания подписки доезжает через onError
            // при первом subscribe(), а не исключением через границу Swift/Kotlin.
            wrapper.markFailed(error.localizedDescription)
            return wrapper
        }
    }

    func getSubscription(channel: String) -> IosRealtimeNativeSubscription? {
        lock.lock()
        defer { lock.unlock() }
        return subscriptions[channel]
    }

    func removeSubscription(subscription: IosRealtimeNativeSubscription) {
        guard let wrapper = subscription as? SwiftCentrifugeSubscription else { return }
        lock.lock()
        if subscriptions[wrapper.channel] === wrapper {
            subscriptions.removeValue(forKey: wrapper.channel)
        }
        let current = client
        lock.unlock()
        // detach до removeSubscription: клиент шлёт onUnsubscribed асинхронно, а снятая
        // подписка уже не должна доносить события до Kotlin-слушателя.
        let inner = wrapper.detach()
        if let inner {
            current?.removeSubscription(inner)
        }
    }

    func close() {
        lock.lock()
        let dying = client
        client = nil
        listener = nil
        let live = Array(subscriptions.values)
        subscriptions.removeAll()
        lock.unlock()
        for wrapper in live {
            wrapper.detach()
        }
        dying?.disconnect()
    }

    func onConnected(_ client: CentrifugeClient, _ event: CentrifugeConnectedEvent) {
        currentListener(for: client)?.onConnected()
    }

    func onConnecting(_ client: CentrifugeClient, _ event: CentrifugeConnectingEvent) {
        currentListener(for: client)?.onConnecting(
            code: Int32(clamping: event.code),
            reason: event.reason
        )
    }

    func onDisconnected(_ client: CentrifugeClient, _ event: CentrifugeDisconnectedEvent) {
        currentListener(for: client)?.onDisconnected(
            code: Int32(clamping: event.code),
            reason: event.reason
        )
    }

    /// В контракте нет события ошибки соединения — не транслируется.
    func onError(_ client: CentrifugeClient, _ event: CentrifugeErrorEvent) {}

    /// Колбэк старого клиента после повторного `connect` или `close` игнорируется по identity.
    private func currentListener(for client: CentrifugeClient) -> IosRealtimeNativeConnectionListener? {
        lock.lock()
        defer { lock.unlock() }
        guard self.client === client else { return nil }
        return listener
    }

    fileprivate static func tokenError(_ message: String?) -> NSError {
        NSError(
            domain: "AgiMate",
            code: -1,
            userInfo: [NSLocalizedDescriptionKey: message ?? "token unavailable"]
        )
    }
}

/**
 * Обёртка подписки над `CentrifugeSubscription`: единственная точка, где события Centrifuge
 * превращаются в вызовы `IosRealtimeNativeSubscriptionListener`.
 *
 * После `detach()` (снятие подписки или `close()` транспорта) слушатель очищается, и колбэки
 * старой подписки игнорируются.
 */
final class SwiftCentrifugeSubscription: NSObject, IosRealtimeNativeSubscription, CentrifugeSubscriptionDelegate {
    let channel: String

    private let lock = NSLock()
    private weak var transport: SwiftCentrifugeRealtimeTransport?
    private var inner: CentrifugeSubscription?
    private var listener: IosRealtimeNativeSubscriptionListener?
    private var failure: String?

    init(
        transport: SwiftCentrifugeRealtimeTransport,
        channel: String,
        listener: IosRealtimeNativeSubscriptionListener
    ) {
        self.transport = transport
        self.channel = channel
        self.listener = listener
    }

    func attach(_ subscription: CentrifugeSubscription) {
        lock.lock()
        inner = subscription
        lock.unlock()
    }

    /// Подписку не удалось создать в Centrifuge: `subscribe()` сообщит ошибку слушателю.
    func markFailed(_ message: String) {
        lock.lock()
        failure = message
        lock.unlock()
    }

    @discardableResult
    func detach() -> CentrifugeSubscription? {
        lock.lock()
        let previous = inner
        inner = nil
        listener = nil
        transport = nil
        lock.unlock()
        return previous
    }

    func subscribe() {
        lock.lock()
        let currentInner = inner
        let failureMessage = failure
        let currentListener = listener
        lock.unlock()
        if let currentInner {
            currentInner.subscribe()
        } else if let failureMessage {
            currentListener?.onError(message: failureMessage)
        }
    }

    func onSubscribed(_ sub: CentrifugeSubscription, _ event: CentrifugeSubscribedEvent) {
        guard let listener = currentListener(for: sub) else { return }
        listener.onSubscribed(recovered: event.recovered, wasRecovering: event.wasRecovering)
    }

    func onSubscribing(_ sub: CentrifugeSubscription, _ event: CentrifugeSubscribingEvent) {
        guard let listener = currentListener(for: sub) else { return }
        listener.onSubscribing(code: Int32(clamping: event.code), reason: event.reason)
    }

    func onUnsubscribed(_ sub: CentrifugeSubscription, _ event: CentrifugeUnsubscribedEvent) {
        guard let listener = currentListener(for: sub) else { return }
        listener.onUnsubscribed(code: Int32(clamping: event.code), reason: event.reason)
    }

    func onError(_ sub: CentrifugeSubscription, _ event: CentrifugeSubscriptionErrorEvent) {
        guard let listener = currentListener(for: sub) else { return }
        listener.onError(message: event.error.localizedDescription)
    }

    func onPublication(_ sub: CentrifugeSubscription, _ event: CentrifugePublicationEvent) {
        guard let listener = currentListener(for: sub) else { return }
        listener.onPublication(data: event.data)
    }

    private func currentListener(for sub: CentrifugeSubscription) -> IosRealtimeNativeSubscriptionListener? {
        lock.lock()
        defer { lock.unlock() }
        guard inner === sub else { return nil }
        return listener
    }
}
