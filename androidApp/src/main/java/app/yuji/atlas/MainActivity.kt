package app.yuji.atlas

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import app.yuji.atlas.core.initPlatformDirs
import app.yuji.atlas.core.AndroidSecrets
import app.yuji.atlas.ui.share.AndroidShare
import app.yuji.atlas.data.Preferences
import app.yuji.atlas.ui.AtlasApp
import app.yuji.atlas.voice.AndroidSpeaker

class MainActivity : ComponentActivity() {
    /** 外部深链 URI：onCreate 与 onNewIntent（App 已在后台）都会更新。 */
    private val deepLink = mutableStateOf<String?>(null)
    private val deepLinkSeq = mutableStateOf(0L)

    // 朗读引擎跟 Activity 走（需要 Context，且销毁时必须 shutdown，否则漏一个 TTS 进程）。
    private lateinit var speaker: AndroidSpeaker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        speaker = AndroidSpeaker(applicationContext)
        Preferences.init(applicationContext)
        initPlatformDirs(applicationContext)
        AndroidSecrets.init(applicationContext)
        AndroidShare.init(applicationContext)
        deepLink.value = intent.parseDeepLink()
        if (deepLink.value != null) deepLinkSeq.value++
        setContent { AtlasApp(deepLink = deepLink.value, speaker = speaker, deepLinkSeq = deepLinkSeq.value) }
    }

    override fun onDestroy() {
        speaker.shutdown()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val parsed = intent.parseDeepLink()
        deepLink.value = parsed
        if (parsed != null) deepLinkSeq.value++
    }

    private fun Intent?.parseDeepLink(): String? =
        this?.takeIf { it.action == Intent.ACTION_VIEW && it.data?.scheme == "yuji" }
            ?.data?.toString()
}
