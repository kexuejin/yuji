package app.yuji.atlas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.core.ai.AiEndpointProfile
import app.yuji.atlas.core.ai.AiGuideSession
import app.yuji.atlas.core.ai.AiSession
import app.yuji.atlas.core.ai.GuideContext
import kotlinx.coroutines.Job

/**
 * AI 导游会话的持有者（review P1：会话上提）。
 *
 * 此前 `session / turns / input / loading` 都是 `AiGuideSheet` 里的 `remember`：切页签、
 * 收起工作台、缩到单栏都会让那份 `remember` 离开组合，对话与正在生成的回答一起消失。
 * 「我和 AI 聊到哪」是**一次浏览**的属性，不是某一次组合的属性，所以搬到 AppState 里，
 * 由平板工作台、平板浮层、手机抽屉三个宿主共用同一份。
 *
 * 协程仍由调用方（宿主）的 scope 启动：手机抽屉关闭时取消正在生成的回答是既有产品决定
 * （防止离开后白烧 BYO 额度），而平板工作台切页签时不取消。会话本身在任何情况下都保留。
 */
class AiGuideConversation {
    private var session: AiGuideSession? = null
    private var sessionProfile: AiEndpointProfile? = null
    private var sessionToken: String? = null

    var turns: List<AiSession.TurnRecord> by mutableStateOf(emptyList())
    var input: String by mutableStateOf("")
    var loading: Boolean by mutableStateOf(false)
    /** 刚发出、尚未生成完毕的问题（立即上屏，不再让用户面对空白等待）。 */
    var pendingQuestion: String? by mutableStateOf(null)
    /** 本轮发送失败时保留的问题，供一键重试或回填编辑。 */
    var failedQuestion: String? by mutableStateOf(null)
    /** 本轮已完成翻检的本地工具 ID 列表，用于多步进度展示。 */
    var completedTools: List<String> by mutableStateOf(emptyList())
    /** 当前正在翻检的本地工具 ID。 */
    var activeTool: String? by mutableStateOf(null)
    var statusHint: String? by mutableStateOf(null)
    var streamingPreview: String by mutableStateOf("")
    var errorMsg: String? by mutableStateOf(null)
    var activeJob: Job? = null

    /** 平板从实体卡点「问 AI 导游」或点带实体锚点的追问时，覆盖当前工作台的上下文。 */
    var activeContextOverride: GuideContext? by mutableStateOf(null)
    /** 平板工作台待消费的自动提问（切到 Guide 页签后由 AiGuideSheet 发出并清空）。 */
    var pendingInitialQuestion: String? by mutableStateOf(null)
    /** 防重组重复自动发同一条 initialQuestion 的去重键。 */
    var lastAutoSubmittedKey: String? = null

    /**
     * 当前端点对应的会话（由 Hearth Sans-IO Rust 引擎驱动）。
     * 端点配置或密钥一变就换新会话（旧对话属于旧端点），否则复用同一个，
     * 保证「离开再回来」仍是同一段对话。
     */
    fun sessionFor(state: AppState): AiGuideSession {
        val profile = state.aiProfile
        val token = state.currentAiToken(profile)
        val existing = session
        if (existing != null && sessionProfile == profile && sessionToken == token) return existing
        val isSwitchingProfile = existing != null
        activeJob?.cancel()
        val created = state.createHearthGuideSession(profile = profile)
        session = created
        sessionProfile = profile
        sessionToken = token
        // 仅在切换端点/密钥时清空旧对话；首次创建会话时保留外部刚写入的上下文或待发问题
        if (isSwitchingProfile) {
            clearUiState()
        }
        return created
    }

    /** 取消正在生成的回答；若当前输入框为空，则把被中止的问题回填方便用户微调重发。 */
    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        val interrupted = pendingQuestion
        if (!interrupted.isNullOrBlank() && input.isBlank()) {
            input = interrupted
        }
        loading = false
        pendingQuestion = null
        completedTools = emptyList()
        activeTool = null
        statusHint = null
        streamingPreview = ""
    }

    /** 开启新对话：终止当前生成、清空底层 Hearth 会话历史与界面状态。 */
    fun reset() {
        activeJob?.cancel()
        activeJob = null
        session?.clear()
        clearUiState()
    }

    private fun clearUiState() {
        turns = emptyList()
        input = ""
        loading = false
        pendingQuestion = null
        failedQuestion = null
        completedTools = emptyList()
        activeTool = null
        statusHint = null
        streamingPreview = ""
        errorMsg = null
        activeContextOverride = null
        pendingInitialQuestion = null
        lastAutoSubmittedKey = null
        activeJob = null
    }
}
