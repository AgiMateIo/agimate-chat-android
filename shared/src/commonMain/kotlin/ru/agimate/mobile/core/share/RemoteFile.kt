package ru.agimate.mobile.core.share

/** Файл вложения так, как его видит скачивание: готовый адрес, имя и тип. */
data class RemoteFile(
    /** Идентификатор файла на сервере — им же назван каталог в кэше. */
    val id: String?,
    val url: String,
    val name: String?,
    val mime: String?,
    /**
     * Версия содержимого. У вложения переписки она известна; листинг файлов её не отдаёт, и тогда
     * версию называет сама ссылка — она подписана на одну версию.
     */
    val version: Int? = null,
) {
    val isImage: Boolean get() = mime?.startsWith("image/") == true
}

/** Куда лёг сохранённый файл — это же и говорим человеку. */
enum class SavedTo { GALLERY, DOWNLOADS, DOCUMENTS }
