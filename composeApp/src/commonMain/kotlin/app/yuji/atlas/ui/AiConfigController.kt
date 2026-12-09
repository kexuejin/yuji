package app.yuji.atlas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.core.SecretStore
import app.yuji.atlas.core.ai.AiEndpointProfile
import app.yuji.atlas.core.ai.AiGuideSession
import app.yuji.atlas.core.ai.AiOrchestrator
import app.yuji.atlas.core.ai.AiProviderPreset
import app.yuji.atlas.core.ai.AnchorValidator
import app.yuji.atlas.core.ai.AtlasQueryTools
import app.yuji.atlas.core.ai.AtlasToolPackage
import app.yuji.atlas.core.ai.CitationKind
import app.yuji.atlas.core.ai.HttpTransport
import app.yuji.atlas.core.ai.LlmProvider
import app.yuji.atlas.core.ai.NarrativeToolPackage
import app.yuji.atlas.core.ai.NoLlm
import app.yuji.atlas.core.ai.OpenAiCompatibleLlmProvider
import app.yuji.atlas.core.ai.ToolPackageRegistry
import app.yuji.atlas.core.ai.ToolRegistry
import app.yuji.atlas.core.ai.createPlatformGuideSession
import app.yuji.atlas.core.ai.platformHttpTransport
import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.platformSecretStore
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.Preferences
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * AI 端点多配置持久化、密钥读写与会话/编排器工厂。
 */
class AiConfigController(private val repo: AtlasRepository) {

    private val aiJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val secretStore by lazy { platformSecretStore() }
    private val aiProfileListSerializer = ListSerializer(AiEndpointProfile.serializer())

    /** M7（WP-22）：已保存的多套 AI 端点配置（支持一键切换云端 / 本地模型）。 */
    var aiProfiles: List<AiEndpointProfile> by mutableStateOf(loadAiProfiles())
        private set

    /** 当前生效的 AI 端点配置。 */
    var aiProfile: AiEndpointProfile by mutableStateOf(resolveInitialActiveProfile())
        private set

    private fun loadAiProfiles(): List<AiEndpointProfile> {
        val rawList = Preferences.getString(AI_PROFILES_KEY)
        if (!rawList.isNullOrBlank()) {
            runCatching {
                val decoded = aiJson.decodeFromString(aiProfileListSerializer, rawList)
                if (decoded.isNotEmpty()) return decoded
            }
        }
        return listOf(loadLegacySingleAiProfile())
    }

    private fun loadLegacySingleAiProfile(): AiEndpointProfile {
        val raw = Preferences.getString(AI_PROFILE_KEY)
        if (!raw.isNullOrBlank()) {
            runCatching {
                return aiJson.decodeFromString(AiEndpointProfile.serializer(), raw)
            }
        }
        return AiEndpointProfile.fromPreset(
            id = "default",
            preset = AiProviderPreset.OPENAI_COMPAT,
        )
    }

    private fun resolveInitialActiveProfile(): AiEndpointProfile {
        val activeId = Preferences.getString(AI_ACTIVE_PROFILE_KEY)
        return aiProfiles.firstOrNull { it.id == activeId } ?: aiProfiles.first()
    }

    private fun persistAiProfiles(list: List<AiEndpointProfile>, active: AiEndpointProfile) {
        aiProfiles = list
        aiProfile = active
        Preferences.putString(AI_PROFILES_KEY, aiJson.encodeToString(aiProfileListSerializer, list))
        Preferences.putString(AI_ACTIVE_PROFILE_KEY, active.id)
        Preferences.putString(
            AI_PROFILE_KEY,
            aiJson.encodeToString(AiEndpointProfile.serializer(), active),
        )
    }

    fun selectAiProfile(profileId: String) {
        val target = aiProfiles.firstOrNull { it.id == profileId } ?: return
        persistAiProfiles(aiProfiles, target)
    }

    fun addAiProfile(preset: AiProviderPreset = AiProviderPreset.DEEPSEEK): AiEndpointProfile {
        val existingIds = aiProfiles.map { it.id }.toSet()
        var idx = aiProfiles.size + 1
        var candidateId = "profile_${preset.name.lowercase()}_$idx"
        while (candidateId in existingIds) {
            idx++
            candidateId = "profile_${preset.name.lowercase()}_$idx"
        }
        val created = AiEndpointProfile.fromPreset(
            id = candidateId,
            preset = preset,
            label = "${preset.labelZh} #$idx",
        )
        persistAiProfiles(aiProfiles + created, created)
        return created
    }

    fun deleteAiProfile(profileId: String): Boolean {
        if (aiProfiles.size <= 1) return false
        val target = aiProfiles.firstOrNull { it.id == profileId } ?: return false
        secretStore.clear(target.profileKeyId())
        val remaining = aiProfiles.filterNot { it.id == profileId }
        val nextActive = if (aiProfile.id == profileId) remaining.first() else aiProfile
        persistAiProfiles(remaining, nextActive)
        return true
    }

    fun currentAiToken(profile: AiEndpointProfile = aiProfile): String? {
        val perProfile = secretStore.get(profile.profileKeyId())?.takeIf { it.isNotBlank() }
        if (perProfile != null) return perProfile
        // 仅默认配置向下兼容 v0.2 旧键，避免多配置间误串密钥
        return if (profile.id == "default") {
            secretStore.get(SecretStore.LLM_API_KEY)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    fun hasAiConfigured(profile: AiEndpointProfile = aiProfile): Boolean {
        val validEndpoint = profile.validate().isEmpty()
        if (!validEndpoint) return false
        return profile.preset == AiProviderPreset.OLLAMA || !currentAiToken(profile).isNullOrBlank()
    }

    fun saveAiProfile(
        next: AiEndpointProfile,
        newToken: String? = null,
        clearToken: Boolean = false,
    ) {
        val updatedList = if (aiProfiles.any { it.id == next.id }) {
            aiProfiles.map { if (it.id == next.id) next else it }
        } else {
            aiProfiles + next
        }
        persistAiProfiles(updatedList, next)
        if (clearToken) {
            secretStore.clear(next.profileKeyId())
            if (next.id == "default") {
                secretStore.clear(SecretStore.LLM_API_KEY)
            }
        } else if (!newToken.isNullOrBlank()) {
            val trimmed = newToken.trim()
            secretStore.put(next.profileKeyId(), trimmed)
            if (next.id == "default") {
                secretStore.put(SecretStore.LLM_API_KEY, trimmed)
            }
        }
    }

    fun createAiProvider(profile: AiEndpointProfile = aiProfile): OpenAiCompatibleLlmProvider =
        OpenAiCompatibleLlmProvider(
            profile = profile,
            credentialProvider = { currentAiToken(profile) },
        )

    internal fun buildAiToolRegistry(): ToolRegistry {
        val corePkg = object : AtlasToolPackage {
            override val id = "core-atlas"
            override fun tools() = AtlasQueryTools(repo).all()
        }
        return ToolPackageRegistry(
            listOf(corePkg, NarrativeToolPackage(repo.narrative)),
        ).buildRegistry(
            setOf(
                Dimension.EVENTS,
                Dimension.PERSONS,
                Dimension.RELATIONS,
                Dimension.WORLD_SYNC,
            ),
        )
    }

    internal fun buildAnchorValidator(): AnchorValidator =
        AnchorValidator { kind, id ->
            when (kind) {
                CitationKind.EVENT -> repo.findEventById(id) != null
                CitationKind.PERSON -> repo.findPerson(id) != null
                CitationKind.PLACE -> repo.findPlace(id) != null
                CitationKind.CITY -> repo.cities().any { it.modern == id }
                CitationKind.PASS -> repo.passes().any { it.key == id }
                CitationKind.POLITY -> repo.polities().any { it.key == id }
                CitationKind.SNAPSHOT -> repo.snapshots().any { it.name == id }
            }
        }

    fun createAiOrchestrator(): AiOrchestrator {
        val provider: LlmProvider = if (hasAiConfigured()) createAiProvider() else NoLlm
        return AiOrchestrator(
            registry = buildAiToolRegistry(),
            provider = provider,
            anchorValidator = buildAnchorValidator(),
        )
    }

    fun createHearthGuideSession(
        profile: AiEndpointProfile = aiProfile,
        transport: HttpTransport = platformHttpTransport(),
        initialSnapshotJson: String? = null,
    ): AiGuideSession =
        createPlatformGuideSession(
            registry = buildAiToolRegistry(),
            profile = profile,
            apiKeyProvider = { currentAiToken(profile) },
            transport = transport,
            anchorValidator = buildAnchorValidator(),
            sessionId = "yuji-guide-${profile.id}",
            initialSnapshotJson = initialSnapshotJson,
        )

    private companion object {
        const val AI_PROFILE_KEY = "ai.profile.v1"
        const val AI_PROFILES_KEY = "ai.profiles.v1"
        const val AI_ACTIVE_PROFILE_KEY = "ai.profile.active"
    }
}
