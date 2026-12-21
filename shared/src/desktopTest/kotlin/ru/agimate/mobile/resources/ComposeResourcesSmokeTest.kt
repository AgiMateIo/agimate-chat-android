package ru.agimate.mobile.resources

import java.util.Locale
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.action_back
import kotlin.test.Test
import kotlin.test.assertEquals

class ComposeResourcesSmokeTest {

    /**
     * Локаль не должна зависеть от машины: Compose-ресурсы на desktop выбирают папку по
     * `Locale.getDefault()`, поэтому обе локали задаются явно и прежняя возвращается обратно.
     */
    @Test
    fun `action_back resource is generated and resolvable`() = runTest {
        assertEquals("action_back", Res.string.action_back.key)
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("Back", getString(Res.string.action_back))

            Locale.setDefault(Locale.forLanguageTag("ru"))
            assertEquals("Назад", getString(Res.string.action_back))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
