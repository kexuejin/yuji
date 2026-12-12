package app.yuji.atlas.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * 文案翻译收口。
 *
 * 全站九成文案由 `AppState.text(zh)` 转换（简/繁/英），但有一批叶子组件
 * （章节标题、编号行、图例、图例按钮、设置页键值行）被调用几十次，
 * 逐个调用点包 `state.text(...)` 既啰嗦又容易漏——漏掉的那几行在真机上就是
 * 「页签英文、正文中文」的半吊子界面。
 *
 * 这些组件自己在渲染前取这个 local 翻译一次：调用点一个字都不用改，
 * 只要它挂在 `AtlasApp` 的 provider 下面。默认恒等（测试、预览不注入也能画）。
 */
val LocalTranslate = compositionLocalOf<(String) -> String> { { it } }

val LocalTranslateArgs = compositionLocalOf<(String, Array<out Any?>) -> String> {
    { template, args -> formatTemplate(template, *args) }
}

/**
 * 在任意 @Composable 作用域里翻译一句话。
 *
 * 和 `AppState.text(zh)` 等价，但不要求手里有 `AppState`——私有 Composable
 * 里拿不到 state 时用它，省得为了翻译一路传参。
 */
@Composable
fun tr(text: String): String = LocalTranslate.current(text)

@Composable
fun tr(template: String, vararg args: Any?): String = LocalTranslateArgs.current(template, args)
