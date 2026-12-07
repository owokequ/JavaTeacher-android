package com.javateacher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

private val lightColors = lightColorScheme(
    primary = Color(0xFF9A4037),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF8DED4),
    onPrimaryContainer = Color(0xFF542C26),
    secondary = Color(0xFF4F6854),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE1EDDC),
    onSecondaryContainer = Color(0xFF36493C),
    tertiary = Color(0xFF634E77),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFECE2F4),
    onTertiaryContainer = Color(0xFF4A375C),
    background = Color(0xFFFFF8EE),
    onBackground = Color(0xFF392B27),
    surface = Color(0xFFFFF8EE),
    onSurface = Color(0xFF392B27),
    onSurfaceVariant = Color(0xFF68564E),
    surfaceVariant = Color(0xFFEFE1D6),
    surfaceContainerLowest = Color(0xFFFFFCF7),
    surfaceContainerLow = Color(0xFFFFF4E7),
    surfaceContainer = Color(0xFFFAEDDF),
    surfaceContainerHigh = Color(0xFFF3E5D8),
    surfaceContainerHighest = Color(0xFFEBDACD),
    outline = Color(0xFF8A7165),
    outlineVariant = Color(0xFFDCC5B7),
)

private val darkColors = darkColorScheme(
    primary = Color(0xFFFFAD9B),
    onPrimary = Color(0xFF4E251E),
    primaryContainer = Color(0xFF593932),
    onPrimaryContainer = Color(0xFFFFE2D9),
    secondary = Color(0xFFB7CAA9),
    onSecondary = Color(0xFF233326),
    secondaryContainer = Color(0xFF354938),
    onSecondaryContainer = Color(0xFFDCEAD3),
    tertiary = Color(0xFFD9C2E8),
    onTertiary = Color(0xFF382846),
    tertiaryContainer = Color(0xFF473B51),
    onTertiaryContainer = Color(0xFFF1E3F8),
    background = Color(0xFF221B18),
    onBackground = Color(0xFFF7EADF),
    surface = Color(0xFF221B18),
    onSurface = Color(0xFFF7EADF),
    onSurfaceVariant = Color(0xFFD8C2B5),
    surfaceVariant = Color(0xFF54443C),
    surfaceContainerLowest = Color(0xFF1B1513),
    surfaceContainerLow = Color(0xFF2A211E),
    surfaceContainer = Color(0xFF342823),
    surfaceContainerHigh = Color(0xFF41322C),
    surfaceContainerHighest = Color(0xFF4D3D35),
    outline = Color(0xFFAA9183),
    outlineVariant = Color(0xFF685348),
)

private val baseTypography = Typography()
private val docker = FontFamily.SansSerif
private val advakenSans = FontFamily.SansSerif
private val igraSans = FontFamily.SansSerif

internal val wordmarkStyle = baseTypography.titleLarge.copy(
    fontFamily = docker,
    letterSpacing = 0.02.em,
)

private val workbookTypography = baseTypography.copy(
    displayLarge = baseTypography.displayLarge.copy(fontFamily = advakenSans),
    displayMedium = baseTypography.displayMedium.copy(fontFamily = advakenSans),
    displaySmall = baseTypography.displaySmall.copy(
        fontFamily = advakenSans, letterSpacing = (-0.025).em,
    ),
    headlineLarge = baseTypography.headlineLarge.copy(
        fontFamily = advakenSans, letterSpacing = (-0.02).em,
    ),
    headlineMedium = baseTypography.headlineMedium.copy(
        fontFamily = advakenSans, letterSpacing = (-0.02).em,
    ),
    headlineSmall = baseTypography.headlineSmall.copy(fontFamily = advakenSans),
    titleLarge = baseTypography.titleLarge.copy(fontFamily = igraSans, fontWeight = FontWeight.SemiBold),
    titleMedium = baseTypography.titleMedium.copy(fontFamily = igraSans, fontWeight = FontWeight.SemiBold),
    titleSmall = baseTypography.titleSmall.copy(fontFamily = igraSans),
    bodyLarge = baseTypography.bodyLarge.copy(fontFamily = igraSans),
    bodyMedium = baseTypography.bodyMedium.copy(fontFamily = igraSans),
    bodySmall = baseTypography.bodySmall.copy(fontFamily = igraSans),
    labelLarge = baseTypography.labelLarge.copy(fontFamily = igraSans, fontWeight = FontWeight.SemiBold),
    labelMedium = baseTypography.labelMedium.copy(fontFamily = igraSans),
    labelSmall = baseTypography.labelSmall.copy(fontFamily = igraSans),
)

@Composable
internal fun TeacherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColors else lightColors,
        typography = workbookTypography,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}

@Composable
internal fun levelTone(index: Int): Color {
    val colors = MaterialTheme.colorScheme
    return when (Math.floorMod(index, 4)) {
        0 -> colors.primaryContainer
        1 -> colors.tertiaryContainer
        2 -> colors.secondaryContainer
        else -> if (isSystemInDarkTheme()) Color(0xFF344754) else Color(0xFFDFEDF7)
    }
}

@Composable
internal fun Page(scrollKey: Any? = Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        key(scrollKey) {
            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(start = 22.dp, top = 8.dp, end = 22.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun LazyPage(content: LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().fillMaxHeight().testTag("lazy-page"),
            contentPadding = PaddingValues(start = 22.dp, top = 8.dp, end = 22.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun Title(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium.copy(lineBreak = LineBreak.Heading))
}

@Composable
internal fun Heading(text: String) {
    Text(text, Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun PrimaryAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled,
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(text)
    }
}

@Composable
internal fun SecondaryAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Text(text)
    }
}

@Composable
internal fun Mascot(modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val ink = if (dark) Color(0xFF3B2420) else Color(0xFF402C25)
    val cup = if (dark) Color(0xFFF0AA94) else Color(0xFFFFBDA7)
    val inside = if (dark) Color(0xFFFFCBBB) else Color(0xFFFFDFC8)
    val saucer = if (dark) Color(0xFF9A706F) else Color(0xFFE5BAC2)
    val steam = if (dark) Color(0xFFFAD1AC) else Color(0xFF854D3C)
    val cheeks = Color(0xFFC16E63)

    Canvas(modifier.aspectRatio(1.25f)) {
        scale(size.width / 160f, size.height / 128f, pivot = Offset.Zero) {
            val contour = Stroke(width = 2.5f, cap = StrokeCap.Round)
            fun path(draw: Path.() -> Unit) = Path().apply(draw)
            fun trace(draw: Path.() -> Unit) = drawPath(path(draw), ink, style = contour)

            drawOval(saucer, topLeft = Offset(20f, 93f), size = Size(118f, 23f))
            trace {
                moveTo(25f, 105f)
                cubicTo(44f, 119f, 109f, 122f, 132f, 103f)
            }
            val handle = path {
                moveTo(107f, 57f)
                cubicTo(148f, 42f, 155f, 85f, 112f, 89f)
                lineTo(114f, 78f)
                cubicTo(140f, 77f, 136f, 54f, 111f, 67f)
                close()
            }
            drawPath(handle, cup)
            drawPath(handle, ink, style = contour)
            val body = path {
                moveTo(33f, 54f)
                cubicTo(33f, 82f, 42f, 105f, 73f, 107f)
                cubicTo(103f, 109f, 117f, 87f, 117f, 54f)
                close()
            }
            drawPath(body, cup)
            drawPath(body, ink, style = contour)
            drawOval(inside, topLeft = Offset(33f, 43f), size = Size(84f, 21f))
            drawOval(ink, topLeft = Offset(33f, 43f), size = Size(84f, 21f), style = contour)
            drawOval(ink, topLeft = Offset(43f, 51f), size = Size(64f, 9f))
            drawPath(path {
                moveTo(55f, 55f)
                cubicTo(64f, 52f, 71f, 52f, 79f, 54f)
            }, inside, style = Stroke(width = 1.4f, cap = StrokeCap.Round))

            drawOval(cheeks, topLeft = Offset(53f, 85f), size = Size(10f, 4f))
            drawOval(cheeks, topLeft = Offset(91f, 85f), size = Size(10f, 4f))
            drawCircle(ink, 2.3f, Offset(64f, 79f))
            drawCircle(ink, 2.3f, Offset(89f, 79f))
            trace {
                moveTo(71f, 83f)
                cubicTo(74f, 89f, 79f, 89f, 82f, 83f)
            }
            drawPath(path {
                moveTo(69f, 11f)
                cubicTo(58f, 11f, 67f, 21f, 58f, 23f)
                cubicTo(67f, 25f, 58f, 35f, 69f, 35f)
                moveTo(84f, 11f)
                cubicTo(95f, 11f, 86f, 21f, 95f, 23f)
                cubicTo(86f, 25f, 95f, 35f, 84f, 35f)
            }, steam, style = contour)
            drawPath(path {
                moveTo(37f, 22f); lineTo(31f, 27f); lineTo(37f, 32f)
                moveTo(112f, 15f); lineTo(118f, 20f); lineTo(112f, 25f)
            }, steam, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
        }
    }
}

@Composable
internal fun OptionIcon(kind: NavGlyph, description: String? = null) {
    val ink = androidx.compose.material3.LocalContentColor.current
    val modifier = Modifier.size(24.dp)
    Canvas(if (description == null) modifier else modifier.semantics { contentDescription = description }) {
        val scale = size.width / 24
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            ink, Offset(x1 * scale, y1 * scale), Offset(x2 * scale, y2 * scale),
            strokeWidth = 2 * scale, cap = StrokeCap.Round,
        )
        when (kind) {
            NavGlyph.Home -> {
                line(3f, 11f, 12f, 4f); line(12f, 4f, 21f, 11f)
                line(6f, 10f, 6f, 20f); line(18f, 10f, 18f, 20f); line(6f, 20f, 18f, 20f)
            }
            NavGlyph.Topics -> {
                line(12f, 7f, 12f, 19f)
                line(4f, 5f, 4f, 17f); line(20f, 5f, 20f, 17f)
                line(4f, 5f, 12f, 7f); line(20f, 5f, 12f, 7f)
                line(4f, 17f, 12f, 19f); line(20f, 17f, 12f, 19f)
            }
            NavGlyph.Review -> {
                drawArc(
                    color = ink,
                    startAngle = 45f,
                    sweepAngle = 315f,
                    useCenter = false,
                    topLeft = Offset(4 * scale, 5 * scale),
                    size = Size(14 * scale, 14 * scale),
                    style = Stroke(2 * scale, cap = StrokeCap.Round),
                )
                line(14f, 8f, 18f, 12f)
                line(18f, 12f, 22f, 8f)
            }
            NavGlyph.Stats -> {
                line(5f, 19f, 19f, 19f); line(7f, 16f, 7f, 11f)
                line(12f, 16f, 12f, 6f); line(17f, 16f, 17f, 9f)
            }
            NavGlyph.Settings -> {
                for ((y, x) in listOf(6f to 9f, 12f to 15f, 18f to 9f)) {
                    line(4f, y, 20f, y); line(x, y - 2f, x, y + 2f)
                }
            }
            NavGlyph.Back -> {
                line(20f, 12f, 4f, 12f)
                line(4f, 12f, 11f, 5f)
                line(4f, 12f, 11f, 19f)
            }
        }
    }
}

internal enum class NavGlyph { Home, Topics, Review, Stats, Settings, Back }

@Composable
internal fun CodeBlock(code: String) {
    SelectionContainer {
        Box(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp))
                .horizontalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Text(code, fontFamily = FontFamily.Monospace, softWrap = false, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun ReadingText(text: String) {
    val blocks = text.split("```")
    blocks.forEachIndexed { index, block ->
        if (index % 2 == 0) {
            if (block.isNotBlank()) SelectionContainer { Text(block.trim()) }
        } else {
            CodeBlock(block.removePrefix("java\n").trim('\n', '\r'))
        }
    }
}
