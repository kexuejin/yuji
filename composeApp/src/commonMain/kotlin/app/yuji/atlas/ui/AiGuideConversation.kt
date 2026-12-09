package app.yuji.atlas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.core.ai.AiEndpointProfile
import app.yuji.atlas.core.ai.AiGuideSession
import app.yuji.atlas.core.ai.AiSession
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
    var statusHint: String? by mutableStateOf(null)
    var streamingPreview: String by mutableStateOf("")
    var errorMsg: String? by mutableStateOf(null)
    var activeJob: Job? = null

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
        val created = state.createHearthGuideSession(profile = profile)
        session = created
        sessionProfile = profile
        sessionToken = token
        turns = emptyList()
        input = ""
        loading = false
        statusHint = null
        streamingPreview = ""
        errorMsg = null
        activeJob = null
        return created
    }

    /** 取消正在生成的回答；已完成的轮次与输入框草稿保留。 */
    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        loading = false
        statusHint = null
        streamingPreview = ""
    }
}
