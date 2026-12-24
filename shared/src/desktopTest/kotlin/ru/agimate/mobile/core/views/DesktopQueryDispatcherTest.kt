package ru.agimate.mobile.core.views

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Доставка принятого запроса моста на EDT: на Windows/Linux CEF UI-поток не совпадает с EDT, а
 * состояние `ViewHostSession` должно трогаться только с UI-потока.
 */
class DesktopQueryDispatcherTest {

    @Test
    fun `accepted query runs on EDT without blocking the caller`() {
        val gateEntered = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        try {
            SwingUtilities.invokeLater {
                gateEntered.countDown()
                releaseGate.await(5, TimeUnit.SECONDS)
            }
            assertTrue(gateEntered.await(5, TimeUnit.SECONDS), "EDT должен занять проверочный барьер")

            val completed = CountDownLatch(1)
            val accepted = AtomicBoolean(false)
            val forbidden = AtomicBoolean(false)
            val bodySeen = AtomicReference<String?>()
            val handledOnEdt = AtomicBoolean(false)
            val dispatcher = DesktopQueryDispatcher(
                isReleased = { false },
                handle = { body ->
                    bodySeen.set(body)
                    handledOnEdt.set(SwingUtilities.isEventDispatchThread())
                },
            )

            val caller = Thread({
                dispatcher.dispatch(
                    body = """{"type":"rpc"}""",
                    onAccepted = {
                        accepted.set(true)
                        completed.countDown()
                    },
                    onForbidden = {
                        forbidden.set(true)
                        completed.countDown()
                    },
                )
            }, "cef-ui-thread-sim")
            caller.start()
            caller.join(2_000)
            assertFalse(caller.isAlive, "dispatch не должен ждать EDT на потоке CEF")
            assertFalse(completed.await(100, TimeUnit.MILLISECONDS), "запрос ждёт освобождения EDT")
            assertTrue(bodySeen.get() == null)

            releaseGate.countDown()
            assertTrue(completed.await(5, TimeUnit.SECONDS), "запрос обработан после освобождения EDT")
            assertEquals("""{"type":"rpc"}""", bodySeen.get())
            assertTrue(handledOnEdt.get(), "handle должен выполняться на EDT")
            assertTrue(accepted.get())
            assertFalse(forbidden.get())
        } finally {
            releaseGate.countDown()
        }
    }

    @Test
    fun `dispatch already on EDT handles inline`() {
        val bodySeen = AtomicReference<String?>()
        val accepted = AtomicBoolean(false)
        val dispatcher = DesktopQueryDispatcher(
            isReleased = { false },
            handle = { bodySeen.set(it) },
        )
        SwingUtilities.invokeAndWait {
            dispatcher.dispatch(
                body = "body",
                onAccepted = { accepted.set(true) },
                onForbidden = { error("не должно быть forbidden") },
            )
            assertEquals("body", bodySeen.get())
            assertTrue(accepted.get())
        }
    }

    @Test
    fun `release before the queued task turns an accepted query into forbidden`() {
        val scheduled = AtomicReference<(() -> Unit)?>()
        val released = AtomicBoolean(false)
        val handled = AtomicBoolean(false)
        val accepted = AtomicBoolean(false)
        val forbidden = AtomicBoolean(false)
        val dispatcher = DesktopQueryDispatcher(
            isReleased = { released.get() },
            handle = { handled.set(true) },
            schedule = { block -> scheduled.set(block) },
        )

        dispatcher.dispatch(
            body = "body",
            onAccepted = { accepted.set(true) },
            onForbidden = { forbidden.set(true) },
        )
        assertFalse(handled.get(), "handle не выполняется до задачи на EDT")
        released.set(true)
        scheduled.get()!!.invoke()

        assertTrue(forbidden.get(), "release до задачи должен дать forbidden")
        assertFalse(accepted.get())
        assertFalse(handled.get(), "состояние сессии после release не трогаем")
    }

    @Test
    fun `released from the start rejects immediately on the scheduled task`() {
        val accepted = AtomicBoolean(false)
        val forbidden = AtomicBoolean(false)
        val dispatcher = DesktopQueryDispatcher(
            isReleased = { true },
            handle = { error("release не должен доходить до handle") },
            schedule = { block -> block() },
        )

        dispatcher.dispatch(
            body = "body",
            onAccepted = { accepted.set(true) },
            onForbidden = { forbidden.set(true) },
        )

        assertTrue(forbidden.get())
        assertFalse(accepted.get())
    }
}
