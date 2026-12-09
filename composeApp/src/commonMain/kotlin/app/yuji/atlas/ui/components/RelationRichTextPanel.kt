package app.yuji.atlas.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.GraphNodeKind
import app.yuji.atlas.engine.RelationGraphModel
import app.yuji.atlas.engine.RichSegment
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.theme.AtlasColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelationRichTextPanel(
    state: AppState,
    model: RelationGraphModel,
    richTab: RichTabMode,
    onTabChange: (RichTabMode) -> Unit,
    selectedNodeKey: String?,
    selectedEdgeId: String?,
    selectedEventId: String?,
    onSelectPerson: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenEvent: (String) -> Unit,
    onPivotPerson: (String, String) -> Unit,
    onPivotEvent: (String, String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RichTabMode.entries.forEach { tab ->
                    val active = richTab == tab
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.clickable { onTabChange(tab) },
                    ) {
                        Text(
                            state.text(tab.labelZh),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (richTab == RichTabMode.PROSE) {
                val prose = buildAnnotatedString {
                    model.summarySegments.forEach { seg ->
                        when (seg) {
                            is RichSegment.Plain -> append(seg.text)
                            is RichSegment.PersonLink -> {
                                withLink(
                                    LinkAnnotation.Clickable(
                                        tag = "person:${seg.key}",
                                        styles = TextLinkStyles(
                                            SpanStyle(
                                                color = AtlasColors.Cinnabar,
                                                fontWeight = FontWeight.Bold,
                                                textDecoration = TextDecoration.Underline,
                                            ),
                                        ),
                                        linkInteractionListener = {
                                            onSelectPerson(seg.key)
                                            onOpenPerson(seg.key)
                                        },
                                    ),
                                ) { append(seg.label) }
                            }
                            is RichSegment.EventLink -> {
                                withLink(
                                    LinkAnnotation.Clickable(
                                        tag = "event:${seg.eventId}",
                                        styles = TextLinkStyles(
                                            SpanStyle(
                                                color = AtlasColors.Jade,
                                                fontWeight = FontWeight.Bold,
                                                textDecoration = TextDecoration.Underline,
                                            ),
                                        ),
                                        linkInteractionListener = { onOpenEvent(seg.eventId) },
                                    ),
                                ) { append("◆ ${seg.label}") }
                            }
                        }
                    }
                }
                Text(prose, style = MaterialTheme.typography.bodySmall)
                return@Column
            }

            val activeEdge = model.edges.firstOrNull { it.id == selectedEdgeId }
                ?: model.edges.firstOrNull { it.fromKey == selectedNodeKey || it.toKey == selectedNodeKey }
                ?: model.edges.firstOrNull()
                ?: return@Column
            val fromNode = model.nodes.firstOrNull { it.key == activeEdge.fromKey }
            val toNode = model.nodes.firstOrNull { it.key == activeEdge.toKey }
            val focusPersonNode = model.nodes.firstOrNull { it.key == selectedNodeKey && it.kind == GraphNodeKind.PERSON }
                ?: model.nodes.firstOrNull { it.key == activeEdge.toKey && it.kind == GraphNodeKind.PERSON }
                ?: model.nodes.firstOrNull { it.kind == GraphNodeKind.PERSON }
            val evId = activeEdge.eventId ?: selectedEventId
            val evObj = evId?.let { state.repo.findEventById(it) }

            val richEdgeText = buildAnnotatedString {
                if (fromNode != null && fromNode.kind == GraphNodeKind.PERSON) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "from:${fromNode.key}",
                            styles = TextLinkStyles(SpanStyle(color = AtlasColors.Cinnabar, fontWeight = FontWeight.Bold)),
                            linkInteractionListener = { onSelectPerson(fromNode.key) },
                        ),
                    ) { append(fromNode.label) }
                } else {
                    append(fromNode?.label ?: activeEdge.fromKey)
                }
                append(" ──【${activeEdge.label}】── ")
                if (toNode != null && toNode.kind == GraphNodeKind.PERSON) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "to:${toNode.key}",
                            styles = TextLinkStyles(SpanStyle(color = AtlasColors.Cinnabar, fontWeight = FontWeight.Bold)),
                            linkInteractionListener = { onSelectPerson(toNode.key) },
                        ),
                    ) { append(toNode.label) }
                } else {
                    append(toNode?.label ?: activeEdge.toKey)
                }
                if (evObj != null) {
                    append(" · ")
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "ev:${evObj.id}",
                            styles = TextLinkStyles(
                                SpanStyle(
                                    color = AtlasColors.Jade,
                                    fontWeight = FontWeight.Bold,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            ),
                            linkInteractionListener = { onOpenEvent(evObj.id) },
                        ),
                    ) { append("◆ ${state.yearShort(evObj.year)}") }
                }
            }
            Text(richEdgeText, style = MaterialTheme.typography.labelMedium)

            if (activeEdge.note.isNotBlank()) {
                Text(
                    state.text(activeEdge.note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (focusPersonNode != null) {
                    OutlinedButton(
                        onClick = { onOpenPerson(focusPersonNode.key) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${focusPersonNode.label} · ${state.text("档案")}", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { onPivotPerson(focusPersonNode.key, focusPersonNode.label) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${state.text("换轴")}：${focusPersonNode.label}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (evObj != null) {
                    OutlinedButton(
                        onClick = { onOpenEvent(evObj.id) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${state.text("事件")}：${state.yearShort(evObj.year)}", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { onPivotEvent(evObj.id, activeEdge.eventTitle ?: state.eventSite(evObj)) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(state.text("以事件展开"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
