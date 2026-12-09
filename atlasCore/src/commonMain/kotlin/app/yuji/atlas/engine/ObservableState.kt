package app.yuji.atlas.engine

import kotlin.concurrent.Volatile
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * 引擎层可观察状态单元抽象：不依赖 Compose Runtime，便于 `:atlasCore` 纯领域模块拆分与纯 JVM 单测。
 * Compose 宿主在入口通过 [EngineState.install] 挂接 `mutableStateOf`，引擎零改动即可驱动 UI 自动重组。
 */
interface StateCell<T> : ReadWriteProperty<Any?, T> {
    var value: T
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
    }
}

private class PlainStateCell<T>(override var value: T) : StateCell<T>

object EngineState {
    @Volatile
    private var factory: (Any?) -> StateCell<Any?> = { PlainStateCell(it) }

    @Suppress("UNCHECKED_CAST")
    fun <T> state(initial: T): StateCell<T> = factory(initial) as StateCell<T>

    fun install(customFactory: (Any?) -> StateCell<Any?>) {
        factory = customFactory
    }

    fun reset() {
        factory = { PlainStateCell(it) }
    }
}
