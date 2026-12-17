package com.example.data.local

/**
 * Status de leitura definido pelo usuário para cada obra da biblioteca.
 * Persistido como texto (nome do enum) na coluna `reading_status`.
 */
enum class ReadingStatus(val label: String) {
    READING("Lendo"),
    COMPLETED("Concluído"),
    DROPPED("Desisti");

    /** Obras abandonadas não participam das verificações automáticas de novos capítulos. */
    val participatesInAutoUpdates: Boolean get() = this != DROPPED

    companion object {
        val DEFAULT: ReadingStatus = READING
        const val DEFAULT_STORAGE_VALUE = "READING"

        /** Conversão tolerante: valores nulos, vazios ou desconhecidos (backups antigos/novos) viram [DEFAULT]. */
        fun fromStorage(raw: String?): ReadingStatus {
            val key = raw?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: DEFAULT
        }
    }
}

/**
 * Regras puras de negócio do status de leitura (testáveis sem Room).
 */
object ReadingStatusRules {
    /** Status ao favoritar uma obra: o escolhido explicitamente ou [ReadingStatus.READING]. */
    fun initialStatusForNewLibraryEntry(explicit: ReadingStatus?): ReadingStatus =
        explicit ?: ReadingStatus.DEFAULT

    /** Status resultante de uma sincronização/abertura de detalhes: nunca altera o escolhido pelo usuário. */
    fun statusAfterPassiveRefresh(current: ReadingStatus): ReadingStatus = current

    /** Define se a obra deve ser verificada/notificada automaticamente. */
    fun shouldCheckForUpdates(status: ReadingStatus): Boolean = status.participatesInAutoUpdates
}

val MangaEntity.readingStatusEnum: ReadingStatus
    get() = ReadingStatus.fromStorage(readingStatus)
