package app.yuji.atlas.map

import app.yuji.atlas.ui.Sheet

/** 依地标类型映射到要打开的抽屉 —— 供 UI 层调用，保持路由单一。 */
fun MapMarker.toSheet(): Sheet = when (kind) {
    MapMarker.Kind.CITY -> Sheet.City(label)
    MapMarker.Kind.PASS -> Sheet.PassDetail(id.removePrefix("pass:"))
    MapMarker.Kind.EVENT -> Sheet.Event(id.removePrefix("event:"))
}
