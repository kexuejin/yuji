package app.yuji.atlas.ui

import androidx.compose.runtime.mutableStateOf
import app.yuji.atlas.engine.EngineState
import app.yuji.atlas.engine.StateCell

/**
 * 将 Compose `mutableStateOf` 挂接到引擎层 [EngineState]，确保引擎源码零 Compose 依赖的同时
 * 完整保留状态变更触发自动重组的能力。
 */
internal object ComposeEngineStateBridge {
    private var installed = false

    fun ensureInstalled() {
        if (installed) return
        installed = true
        EngineState.install { initial ->
            val backing = mutableStateOf(initial)
            object : StateCell<Any?> {
                override var value: Any?
                    get() = backing.value
                    set(v) {
                        backing.value = v
                    }
            }
        }
    }
}
