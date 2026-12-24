package ru.agimate.mobile.core.views

import javax.swing.SwingUtilities

/**
 * Выполняет [block] на EDT: сразу, если уже там, иначе ставит задачу в очередь AWT.
 *
 * Нужен везде, где колбэк CEF приходит с его собственного UI-потока (на Windows/Linux он не
 * совпадает с EDT), а трогать состояние Compose/сеанса можно только на EDT.
 */
internal fun runOnEdt(block: () -> Unit) {
    if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
}
