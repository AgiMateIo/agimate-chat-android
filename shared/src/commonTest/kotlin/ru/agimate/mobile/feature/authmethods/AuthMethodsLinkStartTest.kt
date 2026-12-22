package ru.agimate.mobile.feature.authmethods

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/**
 * Запуск круга привязки: ошибка подготовки адреса или открытия браузера не должна молча теряться,
 * а отмена корутины — не должна превращаться в отказ запуска.
 */
class AuthMethodsLinkStartTest {

    @Test
    fun `successful start returns Started and passes the url to open`() = runTest {
        val opened = mutableListOf<String>()

        val result = startLinkRound(
            begin = { "https://api.agimate.io/user/oauth2/authorization/github?link=1" },
            open = { url ->
                opened += url
                true
            },
        )

        assertEquals(LinkStartResult.Started, result)
        assertEquals(
            listOf("https://api.agimate.io/user/oauth2/authorization/github?link=1"),
            opened,
        )
    }

    @Test
    fun `begin failure returns StartFailed without calling open`() = runTest {
        var openCalls = 0

        val result = startLinkRound(
            begin = { error("bind failed") },
            open = {
                openCalls++
                true
            },
        )

        assertEquals(LinkStartResult.StartFailed, result)
        assertEquals(0, openCalls)
    }

    @Test
    fun `open failure returns StartFailed`() = runTest {
        val result = startLinkRound(
            begin = { "https://example.test/auth" },
            open = { error("browser crashed") },
        )

        assertEquals(LinkStartResult.StartFailed, result)
    }

    @Test
    fun `browser refusal returns BrowserUnavailable`() = runTest {
        val opened = mutableListOf<String>()

        val result = startLinkRound(
            begin = { "https://example.test/auth" },
            open = { url ->
                opened += url
                false
            },
        )

        assertEquals(LinkStartResult.BrowserUnavailable, result)
        assertEquals(listOf("https://example.test/auth"), opened)
    }

    @Test
    fun `cancellation from begin is propagated`() = runTest {
        assertFailsWith<CancellationException> {
            startLinkRound(
                begin = { throw CancellationException("cancelled") },
                open = { true },
            )
        }
    }

    @Test
    fun `cancellation from open is propagated`() = runTest {
        assertFailsWith<CancellationException> {
            startLinkRound(
                begin = { "https://example.test/auth" },
                open = { throw CancellationException("cancelled") },
            )
        }
    }
}
