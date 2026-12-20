package com.example.data.sources

import android.content.Context
import com.example.data.local.SourceConfigDao
import com.example.data.local.SourceConfigEntity
import com.example.data.network.NetworkClient
import com.example.data.sources.impl.MangaDexSource
import com.example.data.sources.impl.NexusToonsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.UUID

data class RegisteredSource(
    val config: SourceConfigEntity,
    val source: MangaSource
)

class SourceRegistry(
    private val context: Context,
    private val sourceConfigDao: SourceConfigDao,
    private val networkClient: NetworkClient,
    preferredLanguageProvider: () -> String,
    allowAdultContentProvider: () -> Boolean = { false }
) {
    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        isLenient = true
    }

    private val nativeSources: MutableMap<String, MangaSource> = linkedMapOf(
        MangaDexSource.SOURCE_ID to MangaDexSource(
            networkClient = networkClient,
            preferredLanguageProvider = preferredLanguageProvider,
            allowAdultContentProvider = allowAdultContentProvider
        ),
        NexusToonsSource.SOURCE_ID to NexusToonsSource(networkClient)
    )

    @androidx.annotation.VisibleForTesting
    internal fun registerTestSource(source: MangaSource) {
        nativeSources[source.id] = source
    }

    private val _registeredSources = MutableStateFlow<List<RegisteredSource>>(emptyList())
    val registeredSources: StateFlow<List<RegisteredSource>> = _registeredSources.asStateFlow()

    val sourceConfigsFlow: Flow<List<SourceConfigEntity>> = sourceConfigDao.observeAllSources()

    suspend fun initialize() = withContext(Dispatchers.IO) {
        // Retrocompatibilidade: fontes nativas descontinuadas (ex.: MangaFire) deixam de aparecer
        // no catálogo, mas mangas/capítulos/downloads antigos no Room permanecem intactos.
        sourceConfigDao.getAllSources()
            .filter { it.isNative && !nativeSources.containsKey(it.id) }
            .forEach { sourceConfigDao.deleteNativeSource(it.id) }

        val existing = sourceConfigDao.getAllSources().associateBy { it.id }

        // Ensure native sources exist in Room
        nativeSources.values.forEachIndexed { idx, src ->
            if (!existing.containsKey(src.id)) {
                sourceConfigDao.upsertSource(
                    SourceConfigEntity(
                        id = src.id,
                        name = src.name,
                        baseUrl = src.baseUrl,
                        language = src.language,
                        preset = "NATIVE_KOTLIN",
                        isNative = true,
                        enabled = true,
                        displayOrder = idx
                    )
                )
            }
        }

        // Load all bundled JSON templates from assets/sources/ on first execution
        val assetFiles = runCatching { context.assets.list("sources").orEmpty() }.getOrDefault(emptyArray())
        assetFiles.filter { it.endsWith(".json", ignoreCase = true) }.forEach { fileName ->
            runCatching {
                val content = context.assets.open("sources/$fileName").bufferedReader().use { it.readText() }
                val definitions = parseDefinitions(content)
                definitions.forEach { def ->
                    if (!existing.containsKey(def.id)) {
                        sourceConfigDao.upsertSource(def.toEntity(json))
                    }
                }
            }
        }

        refreshInMemoryRegistry()
    }

    suspend fun refreshInMemoryRegistry() = withContext(Dispatchers.IO) {
        val configs = sourceConfigDao.getAllSources()
        val built = configs.mapNotNull { config ->
            val source = if (config.isNative) {
                nativeSources[config.id]
            } else {
                runCatching {
                    val def = json.decodeFromString<SourceDefinition>(config.definitionJson)
                    JsonConfigSource(def, networkClient)
                }.getOrNull()
            }
            source?.let { RegisteredSource(config = config, source = it) }
        }
        _registeredSources.value = built
        networkClient.adBlockEngine.registerProtectedHosts(
            built.mapNotNull { it.source.baseUrl.takeIf { url -> url.isNotBlank() } }
        )
    }

    fun getSourceById(sourceId: String): MangaSource? {
        return _registeredSources.value.firstOrNull { it.config.id == sourceId }?.source
            ?: nativeSources[sourceId]
    }

    /** `true` se a fonte existe no registro (nativa ou JSON carregada) ou é o armazenamento local. */
    fun isSourceAvailable(sourceId: String): Boolean =
        sourceId == LOCAL_SOURCE_ID || getSourceById(sourceId) != null

    fun getSourceName(sourceId: String): String {
        if (sourceId == LOCAL_SOURCE_ID) return "Local (Offline)"
        return _registeredSources.value.firstOrNull { it.config.id == sourceId }?.config?.name
            ?: nativeSources[sourceId]?.name
            ?: sourceId
    }

    fun getSourceHeaders(sourceId: String): Map<String, String> =
        getSourceById(sourceId)?.headers.orEmpty()

    internal val adBlockEngine get() = networkClient.adBlockEngine

    internal fun effectiveUserAgent(): String = networkClient.effectiveUserAgent()

    fun getActiveSources(): List<RegisteredSource> =
        _registeredSources.value.filter { it.config.enabled }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val existing = sourceConfigDao.getSource(sourceId)
        if (existing != null && !existing.isNative && existing.definitionJson.isNotBlank()) {
            val updatedDef = runCatching {
                json.decodeFromString<SourceDefinition>(existing.definitionJson).copy(enabled = enabled)
            }.getOrNull()
            if (updatedDef != null) {
                sourceConfigDao.upsertSource(
                    existing.copy(
                        enabled = enabled,
                        definitionJson = json.encodeToString(updatedDef),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                sourceConfigDao.setEnabled(sourceId, enabled)
            }
        } else {
            sourceConfigDao.setEnabled(sourceId, enabled)
        }
        refreshInMemoryRegistry()
    }

    suspend fun saveJsonSource(rawJson: String): Result<SourceDefinition> = withContext(Dispatchers.IO) {
        try {
            val def = json.decodeFromString<SourceDefinition>(rawJson.trim())
            validateCustomDefinition(def)
            sourceConfigDao.upsertSource(def.toEntity(json))
            refreshInMemoryRegistry()
            Result.success(def)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun duplicateSource(sourceId: String): Result<SourceDefinition> = withContext(Dispatchers.IO) {
        try {
            val existing = sourceConfigDao.getSource(sourceId)
                ?: throw IllegalArgumentException("Fonte não encontrada.")
            val originalDef = if (existing.definitionJson.isNotBlank()) {
                json.decodeFromString<SourceDefinition>(existing.definitionJson)
            } else {
                SourceDefinition(
                    id = existing.id,
                    name = existing.name,
                    baseUrl = existing.baseUrl,
                    language = existing.language
                )
            }
            val suffix = UUID.randomUUID().toString().take(6)
            val copy = originalDef.copy(
                id = "${originalDef.id}_$suffix",
                name = "${originalDef.name} (Cópia)",
                enabled = false,
                displayOrder = existing.displayOrder + 1
            )
            sourceConfigDao.upsertSource(copy.toEntity(json))
            refreshInMemoryRegistry()
            Result.success(copy)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteCustomSource(sourceId: String) = withContext(Dispatchers.IO) {
        sourceConfigDao.deleteCustomSource(sourceId)
        refreshInMemoryRegistry()
    }

    suspend fun importJsonBundle(rawJson: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val definitions = parseDefinitions(rawJson)
            require(definitions.isNotEmpty()) { "Nenhuma definição válida encontrada no JSON." }
            definitions.forEach { def ->
                validateCustomDefinition(def)
                sourceConfigDao.upsertSource(def.toEntity(json))
            }
            refreshInMemoryRegistry()
            Result.success(definitions.size)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Applies an OTA sources.json bundle by upserting each custom source into Room while
     * preserving the user's existing enabled/disabled preference and display order,
     * and without touching any library mangas, chapters, bookmarks, or history.
     */
    suspend fun applyOtaSourcesBundle(rawJson: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val definitions = parseDefinitions(rawJson)
            require(definitions.isNotEmpty()) { "Nenhuma definição válida encontrada no pacote de fontes OTA." }
            var upsertedCount = 0
            definitions.forEach { def ->
                if (def.id == LOCAL_SOURCE_ID || nativeSources.containsKey(def.id)) {
                    return@forEach
                }
                validateCustomDefinition(def)
                val existing = sourceConfigDao.getSource(def.id)
                val mergedDef = if (existing != null && !existing.isNative) {
                    def.copy(
                        enabled = existing.enabled,
                        displayOrder = existing.displayOrder
                    )
                } else {
                    def
                }
                sourceConfigDao.upsertSource(mergedDef.toEntity(json))
                upsertedCount++
            }
            require(upsertedCount > 0) { "Nenhuma fonte JSON compatível encontrada no pacote OTA." }
            refreshInMemoryRegistry()
            Result.success(upsertedCount)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncRemoteRepository(repoUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            if (!networkClient.allowLocalhostForTesting) {
                NetworkClient.validateExternalHttpUrl(repoUrl)
            }
            val body = networkClient.executeGet(repoUrl)
            importJsonBundle(body)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun exportAllCustomSourcesJson(): String = withContext(Dispatchers.IO) {
        val defs = sourceConfigDao.getAllSources()
            .filter { !it.isNative && it.definitionJson.isNotBlank() }
            .mapNotNull { entity ->
                runCatching {
                    json.decodeFromString<SourceDefinition>(entity.definitionJson).copy(
                        enabled = entity.enabled,
                        displayOrder = entity.displayOrder
                    )
                }.getOrNull()
            }
        json.encodeToString(defs)
    }

    suspend fun exportCustomSourcesCount(): Int = withContext(Dispatchers.IO) {
        sourceConfigDao.getAllSources().count { !it.isNative && it.definitionJson.isNotBlank() }
    }

    suspend fun moveSourceOrder(sourceId: String, moveUp: Boolean) = withContext(Dispatchers.IO) {
        val list = sourceConfigDao.getAllSources().toMutableList()
        val index = list.indexOfFirst { it.id == sourceId }
        if (index == -1) return@withContext
        val targetIndex = if (moveUp) index - 1 else index + 1
        if (targetIndex !in list.indices) return@withContext
        val item = list.removeAt(index)
        list.add(targetIndex, item)
        list.forEachIndexed { i, entity ->
            if (!entity.isNative && entity.definitionJson.isNotBlank()) {
                val updatedDef = runCatching {
                    json.decodeFromString<SourceDefinition>(entity.definitionJson).copy(displayOrder = i)
                }.getOrNull()
                if (updatedDef != null) {
                    sourceConfigDao.upsertSource(
                        entity.copy(
                            displayOrder = i,
                            definitionJson = json.encodeToString(updatedDef),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                } else {
                    sourceConfigDao.setDisplayOrder(entity.id, i)
                }
            } else {
                sourceConfigDao.setDisplayOrder(entity.id, i)
            }
        }
        refreshInMemoryRegistry()
    }

    private fun validateCustomDefinition(def: SourceDefinition) {
        require(def.id.isNotBlank()) { "O campo 'id' é obrigatório." }
        require(def.id != LOCAL_SOURCE_ID && !nativeSources.containsKey(def.id)) {
            "O ID '${def.id}' é reservado para uma fonte nativa do aplicativo."
        }
        require(def.name.isNotBlank()) { "O campo 'name' é obrigatório." }
        require(def.baseUrl.startsWith("http://") || def.baseUrl.startsWith("https://")) {
            "O campo 'baseUrl' deve começar com https:// ou http://."
        }
    }

    private fun parseDefinitions(rawJson: String): List<SourceDefinition> {
        val element = json.parseToJsonElement(rawJson.trim())
        return when (element) {
            is JsonArray -> json.decodeFromString<List<SourceDefinition>>(rawJson.trim())
            is JsonObject -> {
                if (element.containsKey("sources") && element["sources"] is JsonArray) {
                    json.decodeFromString<List<SourceDefinition>>(element["sources"].toString())
                } else {
                    listOf(json.decodeFromString<SourceDefinition>(rawJson.trim()))
                }
            }
            else -> emptyList()
        }
    }

    private fun SourceDefinition.toEntity(json: Json): SourceConfigEntity = SourceConfigEntity(
        id = id,
        name = name,
        baseUrl = baseUrl,
        language = language,
        preset = preset.name,
        isNative = false,
        enabled = enabled,
        displayOrder = displayOrder,
        definitionJson = json.encodeToString(this),
        updatedAt = System.currentTimeMillis()
    )

    companion object {
        const val LOCAL_SOURCE_ID = "local_storage"

        /**
         * Primeiro candidato (preferência salva, escolha atual...) que ainda esteja ativo; caso
         * contrário, a primeira fonte ativa. Ex.: `mangafire` salvo -> fonte padrão atual.
         */
        fun resolveSelectedSourceId(candidates: List<String?>, activeIds: List<String>): String? =
            candidates.firstOrNull { it != null && it in activeIds } ?: activeIds.firstOrNull()
    }
}
