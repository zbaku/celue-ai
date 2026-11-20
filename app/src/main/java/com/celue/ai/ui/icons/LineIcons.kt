package com.celue.ai.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** 样稿用的线条图标（Lucide，ISC 许可），由 docs/原型 里的 SVG 生成；颜色用 Icon 的 tint。 */
object LineIcons {
    private fun icon(name: String, vararg paths: Triple<String, Float, Boolean>): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for ((d, w, filled) in paths) addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = if (filled) null else SolidColor(Color.Black),
                strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    val activity: ImageVector by lazy { icon("activity", Triple("M22 12h-2.48a2 2 0 0 0-1.93 1.46l-2.35 8.36a.25.25 0 0 1-.48 0L9.24 2.18a.25.25 0 0 0-.48 0l-2.35 8.36A2 2 0 0 1 4.49 12H2", 2.0f, false)) }
    val arrowUp: ImageVector by lazy { icon("arrow-up", Triple("m5 12l7-7l7 7m-7 7V5", 2.0f, false)) }
    val balls: ImageVector by lazy { icon("balls", Triple("M3.1,12.0a3.4,3.4 0 1,0 6.8,0a3.4,3.4 0 1,0 -6.8,0", 2.0f, false), Triple("M8.6,12.0a3.4,3.4 0 1,0 6.8,0a3.4,3.4 0 1,0 -6.8,0", 2.0f, false), Triple("M14.1,12.0a3.4,3.4 0 1,0 6.8,0a3.4,3.4 0 1,0 -6.8,0", 2.0f, false)) }
    val bookOpen: ImageVector by lazy { icon("book-open", Triple("M12 5v16m8.001-2A2 2 0 0 0 22 17V5a2 2 0 0 0-1.999-2L16 3.002A5 5 0 0 0 12 5a5 5 0 0 0-4-2H4a2 2 0 0 0-2 2v12a2 2 0 0 0 1.999 2H8a5 5 0 0 1 4 2a5 5 0 0 1 4-2z", 2.0f, false)) }
    val bookmarkPlus: ImageVector by lazy { icon("bookmark-plus", Triple("M12 7v6m3-3H9m8-7a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z", 2.0f, false)) }
    val calculator: ImageVector by lazy { icon("calculator", Triple("M6.0,2.0h12.0a2.0,2.0 0 0 1 2.0,2.0v16.0a2.0,2.0 0 0 1 -2.0,2.0h-12.0a2.0,2.0 0 0 1 -2.0,-2.0v-16.0a2.0,2.0 0 0 1 2.0,-2.0z", 2.0f, false), Triple("M8 6h8m0 8v4m0-8h.01M12 10h.01M8 10h.01M12 14h.01M8 14h.01M12 18h.01M8 18h.01", 2.0f, false)) }
    val chartColumn: ImageVector by lazy { icon("chart-column", Triple("M3 3v16a2 2 0 0 0 2 2h16m-3-4V9m-5 8V5M8 17v-3", 2.0f, false)) }
    val check: ImageVector by lazy { icon("check", Triple("M20 6L9 17l-5-5", 2.0f, false)) }
    val chevronDown: ImageVector by lazy { icon("chevron-down", Triple("m6 9l6 6l6-6", 2.0f, false)) }
    val chevronLeft: ImageVector by lazy { icon("chevron-left", Triple("m15 18l-6-6l6-6", 2.0f, false)) }
    val chevronRight: ImageVector by lazy { icon("chevron-right", Triple("m9 18l6-6l-6-6", 2.0f, false)) }
    val circleCheck: ImageVector by lazy { icon("circle-check", Triple("M2.0,12.0a10.0,10.0 0 1,0 20.0,0a10.0,10.0 0 1,0 -20.0,0", 2.0f, false), Triple("m16 9l-5.5 5.5L8 12", 2.0f, false)) }
    val circleX: ImageVector by lazy { icon("circle-x", Triple("M2.0,12.0a10.0,10.0 0 1,0 20.0,0a10.0,10.0 0 1,0 -20.0,0", 2.0f, false), Triple("m15 9l-6 6m0-6l6 6", 2.0f, false)) }
    val clipboardCheck: ImageVector by lazy { icon("clipboard-check", Triple("M9.0,2.0h6.0a1.0,1.0 0 0 1 1.0,1.0v2.0a1.0,1.0 0 0 1 -1.0,1.0h-6.0a1.0,1.0 0 0 1 -1.0,-1.0v-2.0a1.0,1.0 0 0 1 1.0,-1.0z", 2.0f, false), Triple("M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2", 2.0f, false), Triple("m9 14l2 2l4-4", 2.0f, false)) }
    val cloud: ImageVector by lazy { icon("cloud", Triple("M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9", 2.0f, false)) }
    val copy: ImageVector by lazy { icon("copy", Triple("M10.0,8.0h10.0a2.0,2.0 0 0 1 2.0,2.0v10.0a2.0,2.0 0 0 1 -2.0,2.0h-10.0a2.0,2.0 0 0 1 -2.0,-2.0v-10.0a2.0,2.0 0 0 1 2.0,-2.0z", 2.0f, false), Triple("M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2", 2.0f, false)) }
    val copyCheck: ImageVector by lazy { icon("copy-check", Triple("m12 15l2 2l4-4", 2.0f, false), Triple("M10.0,8.0h10.0a2.0,2.0 0 0 1 2.0,2.0v10.0a2.0,2.0 0 0 1 -2.0,2.0h-10.0a2.0,2.0 0 0 1 -2.0,-2.0v-10.0a2.0,2.0 0 0 1 2.0,-2.0z", 2.0f, false), Triple("M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2", 2.0f, false)) }
    val download: ImageVector by lazy { icon("download", Triple("M12 15V3m9 12v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", 2.0f, false), Triple("m7 10l5 5l5-5", 2.0f, false)) }
    val eye: ImageVector by lazy { icon("eye", Triple("M2.062 12.348a1 1 0 0 1 0-.696a10.75 10.75 0 0 1 19.876 0a1 1 0 0 1 0 .696a10.75 10.75 0 0 1-19.876 0", 2.0f, false), Triple("M9.0,12.0a3.0,3.0 0 1,0 6.0,0a3.0,3.0 0 1,0 -6.0,0", 2.0f, false)) }
    val eyeOff: ImageVector by lazy { icon("eye-off", Triple("M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575a1 1 0 0 1 0 .696a10.8 10.8 0 0 1-1.444 2.49m-6.41-.679a3 3 0 0 1-4.242-4.242", 2.0f, false), Triple("M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151a1 1 0 0 1 0-.696a10.75 10.75 0 0 1 4.446-5.143M2 2l20 20", 2.0f, false)) }
    val filePenLine: ImageVector by lazy { icon("file-pen-line", Triple("M14.364 13.634a2 2 0 0 0-.506.854l-.837 2.87a.5.5 0 0 0 .62.62l2.87-.837a2 2 0 0 0 .854-.506l4.013-4.009a1 1 0 0 0-3.004-3.004zm.123-5.776A1 1 0 0 1 14 7V2", 2.0f, false), Triple("M20 19.645V20a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l2.516 2.516M8 18h1", 2.0f, false)) }
    val flaskConical: ImageVector by lazy { icon("flask-conical", Triple("M14 2v6a2 2 0 0 0 .245.96l5.51 10.08A2 2 0 0 1 18 22H6a2 2 0 0 1-1.755-2.96l5.51-10.08A2 2 0 0 0 10 8V2M6.453 15h11.094M8.5 2h7", 2.0f, false)) }
    val gitCommitVertical: ImageVector by lazy { icon("git-commit-vertical", Triple("M12 3v6", 2.0f, false), Triple("M9.0,12.0a3.0,3.0 0 1,0 6.0,0a3.0,3.0 0 1,0 -6.0,0", 2.0f, false), Triple("M12 15v6", 2.0f, false)) }
    val hash: ImageVector by lazy { icon("hash", Triple("M4 9h16M4 15h16M10 3L8 21m8-18l-2 18", 2.0f, false)) }
    val history: ImageVector by lazy { icon("history", Triple("M3 12a9 9 0 1 0 9-9a9.75 9.75 0 0 0-6.74 2.74L3 8", 2.0f, false), Triple("M3 3v5h5m4-1v5l4 2", 2.0f, false)) }
    val keyRound: ImageVector by lazy { icon("key-round", Triple("M2.586 17.414A2 2 0 0 0 2 18.828V21a1 1 0 0 0 1 1h3a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h1a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h.172a2 2 0 0 0 1.414-.586l.814-.814a6.5 6.5 0 1 0-4-4z", 2.0f, false), Triple("M16.0,7.5a0.5,0.5 0 1,0 1.0,0a0.5,0.5 0 1,0 -1.0,0", 2.0f, true)) }
    val link: ImageVector by lazy { icon("link", Triple("M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71", 2.0f, false), Triple("M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71", 2.0f, false)) }
    val listChecks: ImageVector by lazy { icon("list-checks", Triple("M13 5h8m-8 7h8m-8 7h8M3 17l2 2l4-4M3 7l2 2l4-4", 2.0f, false)) }
    val loaderCircle: ImageVector by lazy { icon("loader-circle", Triple("M21 12a9 9 0 1 1-6.219-8.56", 2.0f, false)) }
    val menu: ImageVector by lazy { icon("menu", Triple("M3.5 6.5h17M3.5 12h11M3.5 17.5h17", 2.0f, false)) }
    val messageSquarePlus: ImageVector by lazy { icon("message-square-plus", Triple("M22 17a2 2 0 0 1-2 2H6.828a2 2 0 0 0-1.414.586l-2.202 2.202A.71.71 0 0 1 2 21.286V5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2z", 2.0f, false), Triple("M12 8v6m-3-3h6", 2.0f, false)) }
    val messageSquare: ImageVector by lazy { icon("message-square", Triple("M22 17a2 2 0 0 1-2 2H6.828a2 2 0 0 0-1.414.586l-2.202 2.202A.71.71 0 0 1 2 21.286V5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2z", 2.0f, false)) }
    val notebookPen: ImageVector by lazy { icon("notebook-pen", Triple("M13.4 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7.4M2 6h4m-4 4h4m-4 4h4m-4 4h4", 2.0f, false), Triple("M21.378 5.626a1 1 0 1 0-3.004-3.004l-5.01 5.012a2 2 0 0 0-.506.854l-.837 2.87a.5.5 0 0 0 .62.62l2.87-.837a2 2 0 0 0 .854-.506z", 2.0f, false)) }
    val pencil: ImageVector by lazy { icon("pencil", Triple("M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497zM15 5l4 4", 2.0f, false)) }
    val plugZap: ImageVector by lazy { icon("plug-zap", Triple("M6.3 20.3a2.4 2.4 0 0 0 3.4 0L12 18l-6-6l-2.3 2.3a2.4 2.4 0 0 0 0 3.4ZM2 22l3-3m2.5-5.5L10 11m.5 5.5L13 14m5-11l-4 4h6l-4 4", 2.0f, false)) }
    val plus: ImageVector by lazy { icon("plus", Triple("M5 12h14m-7-7v14", 2.0f, false)) }
    val refreshCw: ImageVector by lazy { icon("refresh-cw", Triple("M3 12a9 9 0 0 1 9-9a9.75 9.75 0 0 1 6.74 2.74L21 8", 2.0f, false), Triple("M21 3v5h-5m5 4a9 9 0 0 1-9 9a9.75 9.75 0 0 1-6.74-2.74L3 16", 2.0f, false), Triple("M8 16H3v5", 2.0f, false)) }
    val scrollText: ImageVector by lazy { icon("scroll-text", Triple("M15 12h-5m5-4h-5m9 9V5a2 2 0 0 0-2-2H4", 2.0f, false), Triple("M8 21h12a2 2 0 0 0 2-2v-1a1 1 0 0 0-1-1H11a1 1 0 0 0-1 1v1a2 2 0 1 1-4 0V5a2 2 0 1 0-4 0v2a1 1 0 0 0 1 1h3", 2.0f, false)) }
    val server: ImageVector by lazy { icon("server", Triple("M4.0,2.0h16.0a2.0,2.0 0 0 1 2.0,2.0v4.0a2.0,2.0 0 0 1 -2.0,2.0h-16.0a2.0,2.0 0 0 1 -2.0,-2.0v-4.0a2.0,2.0 0 0 1 2.0,-2.0z", 2.0f, false), Triple("M4.0,14.0h16.0a2.0,2.0 0 0 1 2.0,2.0v4.0a2.0,2.0 0 0 1 -2.0,2.0h-16.0a2.0,2.0 0 0 1 -2.0,-2.0v-4.0a2.0,2.0 0 0 1 2.0,-2.0z", 2.0f, false), Triple("M6 6h.01M6 18h.01", 2.0f, false)) }
    val settings: ImageVector by lazy { icon("settings", Triple("M9.671 4.136a2.34 2.34 0 0 1 4.659 0a2.34 2.34 0 0 0 3.319 1.915a2.34 2.34 0 0 1 2.33 4.033a2.34 2.34 0 0 0 0 3.831a2.34 2.34 0 0 1-2.33 4.033a2.34 2.34 0 0 0-3.319 1.915a2.34 2.34 0 0 1-4.659 0a2.34 2.34 0 0 0-3.32-1.915a2.34 2.34 0 0 1-2.33-4.033a2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915", 2.0f, false), Triple("M9.0,12.0a3.0,3.0 0 1,0 6.0,0a3.0,3.0 0 1,0 -6.0,0", 2.0f, false)) }
    val sparkles: ImageVector by lazy { icon("sparkles", Triple("M11.017 2.814a1 1 0 0 1 1.966 0l1.051 5.558a2 2 0 0 0 1.594 1.594l5.558 1.051a1 1 0 0 1 0 1.966l-5.558 1.051a2 2 0 0 0-1.594 1.594l-1.051 5.558a1 1 0 0 1-1.966 0l-1.051-5.558a2 2 0 0 0-1.594-1.594l-5.558-1.051a1 1 0 0 1 0-1.966l5.558-1.051a2 2 0 0 0 1.594-1.594zM20 2v4m2-2h-4", 2.0f, false), Triple("M2.0,20.0a2.0,2.0 0 1,0 4.0,0a2.0,2.0 0 1,0 -4.0,0", 2.0f, false)) }
    val squarePen: ImageVector by lazy { icon("square-pen", Triple("M12 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7", 2.0f, false), Triple("M18.375 2.625a1 1 0 0 1 3 3l-9.013 9.014a2 2 0 0 1-.853.505l-2.873.84a.5.5 0 0 1-.62-.62l.84-2.873a2 2 0 0 1 .506-.852z", 2.0f, false)) }
    val target: ImageVector by lazy { icon("target", Triple("M2.0,12.0a10.0,10.0 0 1,0 20.0,0a10.0,10.0 0 1,0 -20.0,0", 2.0f, false), Triple("M6.0,12.0a6.0,6.0 0 1,0 12.0,0a6.0,6.0 0 1,0 -12.0,0", 2.0f, false), Triple("M10.0,12.0a2.0,2.0 0 1,0 4.0,0a2.0,2.0 0 1,0 -4.0,0", 2.0f, false)) }
    val trash2: ImageVector by lazy { icon("trash-2", Triple("M10 11v6m4-6v6m5-11v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2", 2.0f, false)) }
    val trendingUp: ImageVector by lazy { icon("trending-up", Triple("M16 7h6v6", 2.0f, false), Triple("m22 7l-8.5 8.5l-5-5L2 17", 2.0f, false)) }
    val trophy: ImageVector by lazy { icon("trophy", Triple("M10 14.66V17a1 1 0 0 1-1 1a2 2 0 0 0-2 2v2m7-7.34V17a1 1 0 0 0 1 1a2 2 0 0 1 2 2v2m.916-12H19.5A2.5 2.5 0 0 0 22 7.5V5a1 1 0 0 0-1-1h-3M4 22h16", 2.0f, false), Triple("M6 9a6 6 0 0 0 12 0V3a1 1 0 0 0-1-1H7a1 1 0 0 0-1 1z", 2.0f, false), Triple("M6.084 10H4.5A2.5 2.5 0 0 1 2 7.5V5a1 1 0 0 1 1-1h3", 2.0f, false)) }
    val x: ImageVector by lazy { icon("x", Triple("M18 6L6 18M6 6l12 12", 2.0f, false)) }
}
