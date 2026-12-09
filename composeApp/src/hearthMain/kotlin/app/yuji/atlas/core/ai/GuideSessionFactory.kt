package app.yuji.atlas.core.ai

/** Hearth 启用时：创建由 Rust Sans-IO 引擎驱动的 [YujiHearthSession]。 */
internal fun createPlatformGuideSession(
    registry: ToolRegistry,
    profile: AiEndpointProfile,
    apiKeyProvider: () -> String?,
    transport: HttpTransport,
    anchorValidator: AnchorValidator,
    sessionId: String,
    initialSnapshotJson: String?,
): AiGuideSession = YujiHearthSession(
    registry = registry,
    profile = profile,
    apiKeyProvider = apiKeyProvider,
    transport = transport,
    anchorValidator = anchorValidator,
    sessionId = sessionId,
    initialSnapshotJson = initialSnapshotJson,
)
