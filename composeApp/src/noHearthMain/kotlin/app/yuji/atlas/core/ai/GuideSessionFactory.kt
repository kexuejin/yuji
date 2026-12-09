package app.yuji.atlas.core.ai

/**
 * 无 Hearth 兜底实现（`-Pyuji.enableHearth=false`）：
 * 直接回退到 `:atlasCore` 纯 Kotlin [AiOrchestrator] + [AiSession]，零原生依赖即可构建与运行 AI 导览。
 */
internal fun createPlatformGuideSession(
    registry: ToolRegistry,
    profile: AiEndpointProfile,
    apiKeyProvider: () -> String?,
    transport: HttpTransport,
    anchorValidator: AnchorValidator,
    sessionId: String,
    initialSnapshotJson: String?,
): AiGuideSession {
    val hasConfig = profile.baseUrl.isNotBlank() && profile.model.isNotBlank()
    val provider: LlmProvider = if (hasConfig) {
        OpenAiCompatibleLlmProvider(
            profile = profile,
            credentialProvider = { apiKeyProvider().orEmpty() },
            transport = transport,
        )
    } else {
        NoLlm
    }
    return AiSession(
        orchestrator = AiOrchestrator(
            registry = registry,
            provider = provider,
            anchorValidator = anchorValidator,
        ),
    )
}
