package ru.agimate.mobile.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class RoutesEncodingTest {

    @Test
    fun `encodeRouteArg encodes reserved bytes in uppercase`() {
        assertEquals("a%2Fb%20c", encodeRouteArg("a/b c"))
        assertEquals("%D0%98%D0%BC%D1%8F", encodeRouteArg("Имя"))
        assertEquals("a-b_c.d~", encodeRouteArg("a-b_c.d~"))
    }

    @Test
    fun `chat route encodes agent id and name`() {
        assertEquals(
            "chat?agentId=a%2Fb&agentName=%D0%98%D0%BC%D1%8F",
            Routes.chat(agentId = "a/b", agentName = "Имя"),
        )
    }

    @Test
    fun `chat route encodes session id and keeps flags`() {
        assertEquals(
            "chat?agentId=a%2Fb&sessionId=s%201&new=1&agentName=%D0%98%D0%BC%D1%8F&agentEnabled=0",
            Routes.chat(
                agentId = "a/b",
                sessionId = "s 1",
                new = true,
                agentName = "Имя",
                agentEnabled = false,
            ),
        )
    }

    @Test
    fun `agentViews route encodes id and name`() {
        assertEquals(
            "agent-views/a%2Fb?agentName=%D0%98%D0%BC%D1%8F%20%D0%B0%D0%B3%D0%B5%D0%BD%D1%82%D0%B0",
            Routes.agentViews("a/b", "Имя агента"),
        )
    }

    @Test
    fun `agentView route encodes all segments`() {
        assertEquals(
            "agent-view/a%2F1/s%202/t%2F3",
            Routes.agentView("a/1", "s 2", "t/3"),
        )
    }
}
