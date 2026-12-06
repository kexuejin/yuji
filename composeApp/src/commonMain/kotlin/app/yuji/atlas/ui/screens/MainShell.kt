package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.composables.icons.lucide.*
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.adaptive.AdaptiveSpec
import app.yuji.atlas.ui.components.GuqinMiniBar
import app.yuji.atlas.ui.components.JacketSheetScaffold
import app.yuji.atlas.ui.components.PaperIsland

/**
 * 主框架：按窗口尺寸分两种布局。
 * - 单栏（手机，含横屏手机）：地图全屏 + 抽屉。导航默认在底部；宽而扁的窗口改用侧轨，
 *   把省下的高度留给地图（见 [AdaptiveSpec.isWideShort]）。
 * - 多栏（折叠/平板，宽且高）：NavigationRail + 左列表 + 右详情三栏。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class, ExperimentalComposeUiApi::class)
@Composable
fun MainShell(state: AppState) {
    val size = calculateWindowSizeClass()
    // 批次 H6：单栏判据把高度也算进去——横屏手机宽 900+dp、高 400dp，按宽度算「三栏」，
    // 结果三栏里没有一栏竖得开（卡片盖满地图）。所以这里不再叫 compact，它说的是「几栏」。
    val singlePane = AdaptiveSpec.isSinglePane(size)
    val rail = AdaptiveSpec.isWideShort(size)

    // 批次 G3：把「哪一种容器」写进 AppState 一次。侧栏/抽屉的分支散在 MainShell 里，
    // 而需要分容器判断的业务逻辑（时间视窗还原）在 AppState 里——它得知道自己在哪一侧。
    // SideEffect 在组合提交后写，不在组合过程中改状态（否则每次布局都要多重组一轮）。
    SideEffect { state.wideLayout = !singlePane }

    // 批次 H10：系统返回。判据放在 AppState 里（`handlesSystemBack`），因为「哪一层该退」
    // 是业务语义，不是布局细节；这里只负责把那一层挂到系统返回键上。
    //
    // 注册位置在 `when` 之前：手机上抽屉的 ModalBottomSheet 内部也挂了一个返回处理，
    // 注册得更晚、按 LIFO 优先，所以抽屉那一支仍归它——我们不在它前面抢滑走动画。
    BackHandler(enabled = state.handlesSystemBack()) { state.systemBack() }

    when {
        singlePane -> CompactShell(state, rail = rail, shortHeight = AdaptiveSpec.isShortHeight(size))
        else -> ExpandedShell(state, size)
    }
}

/**
 * 单栏布局：现状原封不动（含抽屉栈）。
 * [rail] 为真时（横屏手机）把导航从底部挪到左侧：411dp 高的屏上底部导航要吃掉 80dp，
 * 那是近两成高度；横向则大把富余。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactShell(state: AppState, rail: Boolean = false, shortHeight: Boolean = false) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    // 并看页是整屏图版：共用「允许半高」的抽屉时，内容比半屏高抽屉会停在半高位置，
    // 图版被顶到屏幕中部、上方看着空一片。给它单独一个「不允许半高」的状态。
    // 其余抽屉保持半高起步的老手感（列表类抽屉可以往上拖）。
    val fullSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isMultiJourney = state.sheet is Sheet.MultiJourney
    // 城市沿革在 F2 之后有「沿革 + 历代归属 + 此地大事」三段，半高抽屉会把它裁在
    // 屏幕外（真机实测：三国那一行直接看不见，且半高态下滚不动）。让它直接全高开，
    // 由内部 LazyColumn 滚动——和事件总览一样长得像一页而不是半张纸。
    val isTallSheet = isMultiJourney || state.sheet is Sheet.City || state.sheet is Sheet.AiGuide
    // 批次 H6：竖向只有一格时「半高」本身没有意义——411dp 的屏上那是 200dp，
    // 抽屉里连一张卡都放不下，用户还得先往上拖。这类窗口一律全高开。
    val forceFull = isTallSheet || shortHeight

    Scaffold(
        bottomBar = { if (!rail) BottomNav(state.screen, onSelect = { navigateTo(state, it) }, translate = state::text) },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding)) {
            if (rail) NavRail(state.screen, onSelect = { navigateTo(state, it) }, translate = state::text)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // 并看图版页独占整屏：底下的整屏舆图既看不见，还会被并看轨道取景改掉主地图视野
                if (state.sheet !is Sheet.MultiJourney) ScreenContent(state)
                // v0.4 全局古琴悬浮微播条：贴底安全区悬浮，避免压住搜索展开态或二级页 Tab
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.guqinBarVisible && !state.bareMap,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 12.dp,
                            end = if (state.screen == AtlasScreen.Chronicle) 68.dp else 12.dp,
                            bottom = when {
                                state.screen != AtlasScreen.Chronicle -> 10.dp
                                shortHeight -> 118.dp
                                else -> 192.dp
                            },
                        ),
                ) {
                    GuqinMiniBar(state = state, onDismiss = { state.toggleGuqinBar(false) })
                }
                if (state.sheet != Sheet.None) {
                    ModalBottomSheet(
                        onDismissRequest = { state.closeSheet() },
                        // 同上：抽屉默认 surfaceContainerLow 也是基线淡紫，压一层宣纸色
                        containerColor = MaterialTheme.colorScheme.surface,
                        sheetState = if (forceFull) fullSheetState else sheetState,
                        // 并看页要整屏：抽屉高度由内容决定，内容里的 fillMaxSize 在「不限高」测量下会折叠成内容高度，
                        // 只在并看这一种抽屉上显式撑满（其余抽屉保持「按内容高度」的常规抽屉手感）。
                        modifier = if (isMultiJourney) {
                            Modifier.fillMaxWidth().fillMaxHeight()
                        } else Modifier.fillMaxWidth(),
                    ) {
                        // 并看抽屉整屏化：图版（按路线比例开窗）贴顶，其余全给读数与站点列表。
                        // 抽屉若只占内容高度，图版上方会留一大片纸底——正是要消掉的那个问题。
                        // 内容根上的 fillMaxSize 在抽屉「不限高」测量下会折叠成内容高度，
                        // 所以这里用 BoxWithConstraints 拿到抽屉的可用高度再显式定高。
                        if (isMultiJourney) {
                            BoxWithConstraints {
                                val fullH = if (maxHeight.value.isFinite()) maxHeight else 720.dp
                                Column(Modifier.fillMaxWidth().height(fullH)) {
                                    MultiJourneySheet(state, expanded = true, band = true)
                                }
                            }
                        } else SheetContent(state, shortHeight)
                    }
                }
            }
        }
    }
}

/** 平板/折叠布局（v0.4 沉浸工作台）：极简左轨 + 左列表（与右工作台互斥）+ 全屏主视图 + 右侧浮动宣纸工作台。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpandedShell(state: AppState, size: androidx.compose.material3.windowsizeclass.WindowSizeClass) {
    val isMapScreen = state.screen == AtlasScreen.Chronicle || state.screen == AtlasScreen.Persons
    val isBare = state.bareMap && isMapScreen
    Row(Modifier.fillMaxSize()) {
        if (!isBare) NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
            navItems().forEach { item ->
                NavigationRailItem(
                    selected = state.screen == item.screen,
                    onClick = {
                        navigateTo(state, item.screen)
                        if (item.screen == AtlasScreen.Persons) {
                            state.toggleExplorePane(true)
                        }
                    },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    icon = { androidx.compose.material3.Icon(item.icon, contentDescription = null) },
                    label = { Text(state.text(item.label)) },
                )
            }
            Spacer(Modifier.weight(1f))
            NavigationRailItem(
                selected = state.guqinBarVisible,
                onClick = { state.toggleGuqinBar() },
                icon = { androidx.compose.material3.Icon(Lucide.Music2, contentDescription = null) },
                label = { Text(state.text("古琴")) },
            )
            NavigationRailItem(
                selected = !state.listPaneCollapsed,
                onClick = { state.toggleListPane() },
                icon = { androidx.compose.material3.Icon(Lucide.PanelLeft, contentDescription = null) },
                label = { Text(state.text("列表")) },
            )
            NavigationRailItem(
                selected = state.explorePaneOpen,
                onClick = { state.toggleExplorePane() },
                icon = { androidx.compose.material3.Icon(Lucide.Sparkles, contentDescription = null) },
                label = { Text(state.text("工作台")) },
            )
            NavigationRailItem(
                selected = state.bareMap,
                onClick = { state.toggleBareMap() },
                icon = { androidx.compose.material3.Icon(Lucide.Maximize2, contentDescription = null) },
                label = { Text(state.text("净图")) },
            )
        }
        Row(Modifier.fillMaxSize()) {
            if (!isBare && !state.listPaneCollapsed) {
                Box(Modifier.width(AdaptiveSpec.listPaneWidth(size)).fillMaxHeight()) {
                    ListPane(state)
                    TextButton(
                        onClick = { state.toggleListPane(true) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp)
                            .clearAndSetSemantics { contentDescription = "收起列表" },
                    ) {
                        Text(state.text("‹ 收起"), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
            // 全屏沉浸主画布 + 浮动宣纸工作台与古琴微播条
            val exploreWidth = AdaptiveSpec.explorePaneWidth(size)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                DetailPane(state, explorePaneWidth = exploreWidth)
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.guqinBarVisible && !isBare,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = 16.dp,
                            top = if (state.screen == AtlasScreen.Chronicle) 92.dp else 16.dp,
                        )
                        .widthIn(max = 310.dp),
                ) {
                    GuqinMiniBar(state = state, onDismiss = { state.toggleGuqinBar(false) })
                }
                if (!isBare && state.explorePaneOpen) {
                    PaperIsland(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(exploreWidth)
                            .fillMaxHeight()
                            .padding(12.dp),
                        shape = RoundedCornerShape(20.dp),
                        elevation = 8.dp,
                    ) {
                        ExploreWorkbenchPane(state)
                    }
                }
            }
        }
    }
}

/** 切页签时清掉旧详情，避免平板上切页后右栏残留上一个页签的详情。 */
private fun navigateTo(state: AppState, screen: AtlasScreen) {
    if (state.screen != screen) {
        state.screen = screen
        // 批次 H1：选中由抽屉栈派生，clearDetail() 一次收干净（不再 select + clearSheets 两次写）
        state.clearDetail()
    }
}

/** 单一数据源：所有页签共用这份导航项定义（label + 印章式图标）。 */
private data class NavItem(val screen: AtlasScreen, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

/** v0.4 一级导航收敛为 4 项（古琴升级为全局悬浮微播 + 典藏入口，不再占据一级底栏）。 */
private fun navItems(): List<NavItem> = listOf(
    NavItem(AtlasScreen.Chronicle, "舆图", Lucide.Map),
    NavItem(AtlasScreen.Persons, "探索", Lucide.Compass),
    NavItem(AtlasScreen.Quiz, "寻址", Lucide.Crosshair),
    NavItem(AtlasScreen.Settings, "典藏", Lucide.Settings),
)

/**
 * 横屏手机的导航：与 [BottomNav] 同一份 navItems，换成左侧竖排。
 * 高度只有一格的窗口里，底部导航栏 80dp 是近两成屏高；侧轨花的是横向富余。
 * 配色与底部导航一致（朱砂 + 朱砂淡底），不写默认值——默认是基线淡紫/绿色那套。
 */
@Composable
private fun NavRail(current: AtlasScreen, onSelect: (AtlasScreen) -> Unit, translate: (String) -> String = { it }) {
    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
        navItems().forEach { item ->
            NavigationRailItem(
                selected = current == item.screen,
                onClick = { onSelect(item.screen) },
                colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                icon = { androidx.compose.material3.Icon(item.icon, contentDescription = null) },
                label = { Text(translate(item.label)) },
            )
        }
    }
}

@Composable
private fun BottomNav(current: AtlasScreen, onSelect: (AtlasScreen) -> Unit, translate: (String) -> String = { it }) {
    // 显式 containerColor：不写时取 surfaceContainer，2026-12-03 用户真机截图指出
    // 「底部导航配色不对」——那一圈淡紫不是我们的 token，是 Material 基线色。
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        navItems().forEach { item ->
            NavigationBarItem(
                selected = current == item.screen,
                onClick = { onSelect(item.screen) },
                // 批次 C：显式给足四种颜色。Material3 的默认值里选中文字走 onSecondaryContainer、
                // 指示器走 secondaryContainer —— 不覆盖时真机上是「朱砂图标 + 绿色文字 + 淡紫药丸」
                // 三种色系打架（截图实测文字 (74,124,89) = Jade）。这里统一成朱砂 + 朱砂淡底。
                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                // 视觉精修：印章式矢量图标（朱砂色跟随选中态），不再是无信息量的圆点
                icon = { androidx.compose.material3.Icon(item.icon, contentDescription = null) },
                label = { Text(translate(item.label)) },
            )
        }
    }
}

/** Compact 下各页签的完整内容（现状）。 */
@Composable
private fun ScreenContent(state: AppState) {
    Crossfade(targetState = state.screen, animationSpec = tween(250)) { screen ->
        when (screen) {
            AtlasScreen.Chronicle -> MapScreen(state)
            AtlasScreen.Persons -> PersonsScreen(state)
            AtlasScreen.Quiz -> QuizScreen(state)
            AtlasScreen.Audio -> AudioScreen(state)
            AtlasScreen.Settings -> SettingsScreen(state)
        }
    }
}

@Composable
private fun SheetContent(state: AppState, shortHeight: Boolean = false) {
    // 系统手势条/导航栏 inset：所有抽屉内容统一推离底部，避免「朝代快选」标题、
    // 城市沿革末条、行迹分享 URL 被压住。只在这里加一次，覆盖手机全部 8 个抽屉；
    // 平板右栏复用 Sheet 内容但不走本函数，也无系统导航栏，不受影响。
    val sheetInset = Modifier.navigationBarsPadding()
    // 书衣年谱：所有二级页统一裹进册页外框 + 左缘编年带（时间锚）。
    // TimelineSheet 单独处理——它本身已是时间面板，再套编年带会重复。
    when (val sheet = state.sheet) {
        Sheet.Timeline -> Box(sheetInset) { TimelineSheet(state) }
        Sheet.None -> {}
        // 批次A1：抽屉内容淡入。不用 slide——ModalBottomSheet 本身已有上滑，
        // 叠加垂直位移会变成「两段式」抖动；这里只做呼吸式透明度入场，并按抽屉类型
        // 重新挂载，保证每次切换抽屉都能看到入场而不是复用上一次的可见态。
        else -> key(sheet) {
            AnimatedVisibility(
                visible = true,
                enter = fadeIn(animationSpec = tween(200)),
                exit = fadeOut(animationSpec = tween(120)),
            ) {
                Box(sheetInset) {
                    // 批次 H3：城市回执条只占一条，编年带跟着收短（否则 240dp 的带子
                    // 会把一条回执顶成四成屏高，下面空一片纸）
                    JacketSheetScaffold(
                        state,
                        // 批次 H6：竖向只有一格的屏（横屏手机 411dp）上，240dp 的编年带
                        // 要吃掉近六成高度，页面只剩一条缝——带子只是时间锚，收到 132dp。
                        bandHeight = if (state.cityPeek || shortHeight) 132.dp else 240.dp,
                    ) {
                        when (sheet) {
                            is Sheet.City -> CitySheet(state, sheet.modern)
                            is Sheet.Person -> PersonSheet(state, sheet.key)
                            Sheet.MultiSelect -> MultiSelectSheet(state)
                            Sheet.MultiJourney -> MultiJourneySheet(state)
                            is Sheet.Event -> EventSheet(state, sheet.id)
                            is Sheet.EventStory -> EventJourneySheet(state, sheet.key)
                            Sheet.Events -> EventsOverview(state)
                            is Sheet.PassDetail -> PassDetailSheet(state, sheet.key)
                            is Sheet.Polity -> PolitySheet(state, sheet.key)
                            is Sheet.AiGuide -> AiGuideSheet(state, sheet.context, sheet.initialQuestion)
                            Sheet.Passes -> PassesSheet(state)
                            Sheet.MarkerList -> MarkerListSheet(state)
                            Sheet.Cities -> CitiesSheet(state)
                            // 不再需要 `else -> {}`：when 保持穷尽，避免新增 Sheet 忘了挂载。
                            Sheet.None, Sheet.Timeline -> { }
                        }
                    }
                }
            }
        }
    }
}
