package ru.agimate.mobile.core.platform

/**
 * Как устройство называется в списке «мои устройства». Без имени там оказалась бы строка
 * User-Agent, что человеку ни о чём не говорит.
 *
 * Временная Android-реализация — `AndroidDeviceInfo` (`Build.MANUFACTURER`/`Build.MODEL`).
 */
interface DeviceInfo {
    val name: String
}

/**
 * Собирает имя устройства из производителя и модели: модель, уже начинающаяся с производителя, не
 * дублирует его; пустое имя заменяется на «Android»; первая буква строки — заглавная.
 */
fun deviceNameFrom(manufacturer: String?, model: String?): String {
    val manufacturer = manufacturer.orEmpty().trim()
    val model = model.orEmpty().trim()
    val name = when {
        model.startsWith(manufacturer, ignoreCase = true) -> model
        manufacturer.isBlank() -> model
        else -> "$manufacturer $model"
    }.trim()
    return name.ifBlank { "Android" }.replaceFirstChar { it.uppercase() }
}
