package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.launch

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

    if (state.posterOpen) {
        AtlasPosterDialog(state = state, onDismiss = { state.closePoster() })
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
    // 原型：抽屉把手上点一下即可在半屏/全屏之间切换（不只靠拖）。
    val sheetScope = rememberCoroutineScope()
    val isMultiJourney = state.sheet is Sheet.MultiJourney
    // 城市沿革在 F2 之后有「沿革 + 历代归属 + 此地大事」三段，半高抽屉会把它裁在
    // 屏幕外（真机实测：三国那一行直接看不见，且半高态下滚不动）。让它直接全高开，
    // 由内部 LazyColumn 滚动——和事件总览一样长得像一页而不是半张纸。
    val isTallSheet = isMultiJourney || state.sheet is Sheet.City || state.sheet is Sheet.AiGuide
    // 批次 H6：竖向只有一格时「半高」本身没有意义——411dp 的屏上那是 200dp，
    // 抽屉里连一张卡都放不下，用户还得先往上拖。这类窗口一律全高开。
    val forceFull = isTallSheet || shortHeight

    // 原型：4-Tab 是悬浮玻璃胶囊（左右 12、高 56、圆角 20），压在内容之上而不是通栏底栏。
    // 因此不再占用 Scaffold.bottomBar；二级页自己留出 76dp 底部安全区，舆图页由底部底座让位。
    Scaffold { padding ->
        Row(Modifier.fillMaxSize().padding(padding)) {
            if (rail) NavRail(state.screen, onSelect = { navigateTo(state, it) }, translate = state::text)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // 并看图版页独占整屏：底下的整屏舆图既看不见，还会被并看轨道取景改掉主地图视野
                Box(
                    Modifier.fillMaxSize().padding(
                        bottom = if (rail || state.screen == AtlasScreen.Chronicle) 0.dp else 76.dp,
                    )
                ) {
                    if (state.sheet !is Sheet.MultiJourney) ScreenContent(state)
                }
                // v0.4 全局古琴悬浮微播条：原型在舆图页浮于顶部（top 112、右侧让开工具列），
                // 其余页面贴底；净图模式下与全部 chrome 一起隐藏。
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.guqinBarVisible && !state.bareMap,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                    modifier = if (!rail && state.screen == AtlasScreen.Chronicle) {
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 12.dp, end = 56.dp, top = 112.dp)
                    } else {
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = 12.dp,
                                end = if (rail) 12.dp else 12.dp,
                                bottom = when {
                                    rail -> 10.dp
                                    state.screen != AtlasScreen.Chronicle -> 76.dp
                                    shortHeight -> 118.dp
                                    else -> 192.dp
                                },
                            )
                    },
                ) {
                    GuqinMiniBar(state = state, onDismiss = { state.toggleGuqinBar(false) })
                }
                if (state.sheet != Sheet.None) {
                    ModalBottomSheet(
                        onDismissRequest = { state.closeSheet() },
                        // 同上：抽屉默认 surfaceContainerLow 也是基线淡紫，压一层宣纸色
                        containerColor = MaterialTheme.colorScheme.surface,
                        sheetState = if (forceFull) fullSheetState else sheetState,
                        dragHandle = {
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 10.dp)
                                    .clickable(enabled = !forceFull) {
                                        sheetScope.launch {
                                            if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                                                sheetState.expand()
                                            } else {
                                                sheetState.partialExpand()
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.width(32.dp).height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                                )
                            }
                        },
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
                if (!rail && !state.bareMap) {
                    BottomNav(
                        current = state.screen,
                        onSelect = { navigateTo(state, it) },
                        translate = state::text,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}

/** 平板/折叠布局（v0.4 沉浸工作台）：极简左轨 + 左列表（与右工作台互斥）+ 全屏主视图 + 右侧浮动宣纸工作台。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpandedShell(state: AppState, size: androidx.compose.material3.windowsizeclass.WindowSizeClass) {
    // AI 导游的协程挂在外壳上而不是页签内容上：切页签 / 收起工作台不该取消正在生成的回答。
    val guideScope = rememberCoroutineScope()
    val isMapScreen = state.screen == AtlasScreen.Chronicle || state.screen == AtlasScreen.Persons
    val isBare = state.bareMap && isMapScreen
    // 平板真机实测：本分支不经过 Scaffold，状态栏那一整条里的按钮点不到——
    // 探索工作台头部的「沙盘推演」「收起 ✕」、年份徽章、搜索框都被系统状态栏窗口吃掉触摸。
    // 单栏分支由 Scaffold 的 contentWindowInsets 自动让位，这里必须显式补上。
    // review P2：此前只有 statusBarsPadding()，内容会压到系统导航条/手势条下面。
    Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        if (!isBare) TabletRail(state)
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
                    // 原型平板把古琴条放在左下、底部底座之上。
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 20.dp, bottom = 156.dp)
                        .widthIn(max = 290.dp),
                ) {
                    GuqinMiniBar(state = state, onDismiss = { state.toggleGuqinBar(false) })
                }
                if (!isBare && state.explorePaneOpen) {
                    PaperIsland(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(exploreWidth)
                            .fillMaxHeight()
                            .padding(16.dp),
                        shape = RoundedCornerShape(20.dp),
                        elevation = 8.dp,
                    ) {
                        ExploreWorkbenchPane(state, guideScope = guideScope)
                    }
                }
            }
        }
    }
}

/**
 * 原型平板左轨：68dp 窄轨，顶部「禹」印章，四项主入口，底部放古琴 / 工作台 / 净图（列表开关作为附加项保留）。
 * 不用 Material 的 NavigationRail：它的 80dp 宽度与指示器形态跟原型差一截。
 */
@Composable
private fun TabletRail(state: AppState) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxHeight().width(AdaptiveSpec.RailWidth),
    ) {
        // 高度只有一格的窗口（1600×480 实测）里 8 个入口放不下，此前 Column 直接溢出、
        // 「净图」「列表」被裁掉且无法滚到。这里按可用高度切换紧凑 + 可滚模式。
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 600.dp
            val itemPad = if (compact) 3.dp else 6.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp, vertical = if (compact) 4.dp else 10.dp)
                    .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(if (compact) 24.dp else 30.dp).clip(RoundedCornerShape(7.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "禹",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Spacer(Modifier.height(if (compact) 4.dp else 10.dp))
                navItems().forEach { item ->
                    TabletRailItem(
                        selected = state.screen == item.screen,
                        onClick = {
                            navigateTo(state, item.screen)
                            if (item.screen == AtlasScreen.Persons) state.toggleExplorePane(true)
                        },
                        icon = item.icon,
                        label = state.text(item.label),
                        verticalPadding = itemPad,
                    )
                }
                if (compact) {
                    Spacer(Modifier.height(6.dp))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                TabletRailItem(state.guqinBarVisible, { state.toggleGuqinBar() }, Lucide.Music2, state.text("古琴"), itemPad)
                TabletRailItem(state.explorePaneOpen, { state.toggleExplorePane() }, Lucide.Sparkles, state.text("工作台"), itemPad)
                TabletRailItem(state.bareMap, { state.toggleBareMap() }, Lucide.Maximize2, state.text("净图"), itemPad)
                TabletRailItem(!state.listPaneCollapsed, { state.toggleListPane() }, Lucide.PanelLeft, state.text("列表"), itemPad)
            }
        }
    }
}

@Composable
private fun TabletRailItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    verticalPadding: androidx.compose.ui.unit.Dp = 6.dp,
) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = verticalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer
                else androidx.compose.ui.graphics.Color.Transparent,
            ),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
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
    NavItem(AtlasScreen.Settings, "典藏", Lucide.LayoutGrid),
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

/**
 * 手机 4-Tab 悬浮玻璃胶囊（原型 `.m-nav-bar`：左右 12、高 56、圆角 20、选中项朱砂淡底 pill）。
 * 不再是 Material 通栏底栏——原型里它浮在舆图与二级页之上。
 */
@Composable
private fun BottomNav(
    current: AtlasScreen,
    onSelect: (AtlasScreen) -> Unit,
    translate: (String) -> String = { it },
    modifier: Modifier = Modifier,
) {
    PaperIsland(
        modifier = modifier.padding(horizontal = 12.dp).height(56.dp),
        shape = RoundedCornerShape(20.dp),
        elevation = 8.dp,
    ) {
        Row(Modifier.fillMaxSize().padding(4.dp)) {
            navItems().forEach { item ->
                val selected = current == item.screen
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { onSelect(item.screen) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.material3.Icon(
                        item.icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        translate(item.label),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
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
                            Sheet.World -> WorldSheet(state)
                            is Sheet.PassDetail -> PassDetailSheet(state, sheet.key)
                            is Sheet.Polity -> PolitySheet(state, sheet.key)
                            is Sheet.Idiom -> IdiomSheet(state, sheet.id)
                            is Sheet.AiGuide -> AiGuideSheet(
                                state, sheet.context, sheet.initialQuestion,
                                onClose = { state.closeSheet() },
                            )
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
