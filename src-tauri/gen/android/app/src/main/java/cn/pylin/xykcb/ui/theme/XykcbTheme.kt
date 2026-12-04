package cn.pylin.xykcb.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import cn.pylin.xykcb.AppearanceState
import cn.pylin.xykcb.ShellPrefs

val XiaoyuTeal = Color(0xFF00C29C)
val LightPageBackground = Color(0xFFF3F5F9)
val DarkPageBackground = Color(0xFF0C0E13)

@Composable
fun XykcbTheme(
    appearance: AppearanceState,
    content: @Composable () -> Unit,
) {
    val isDark = when (appearance.themeMode) {
        ShellPrefs.THEME_DARK -> true
        ShellPrefs.THEME_LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    val brand = remember(appearance.brandColorHex) {
        parseHexColor(appearance.brandColorHex, Color(0xFF34C759))
    }
    val onBrand = if (brand.luminance() > 0.58f) Color(0xFF1C1917) else Color.White

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = brand,
            onPrimary = onBrand,
            primaryContainer = blend(brand, Color(0xFF1A1F28), 0.24f),
            onPrimaryContainer = blend(brand, Color.White, 0.72f),
            secondary = blend(brand, Color(0xFF9CA3AF), 0.35f),
            onSecondary = Color.White,
            background = DarkPageBackground,
            onBackground = Color(0xFFF3F4F6),
            surface = Color(0xFF151820),
            onSurface = Color(0xFFF3F4F6),
            surfaceVariant = Color(0xFF1E222D),
            onSurfaceVariant = Color(0xFF9CA3AF),
            outline = Color.White.copy(alpha = 0.14f),
            outlineVariant = Color.White.copy(alpha = 0.085f),
            error = Color(0xFFF87171),
            onError = Color(0xFF2B0A0A),
        )
    } else {
        lightColorScheme(
            primary = brand,
            onPrimary = onBrand,
            primaryContainer = blend(brand, Color.White, 0.16f),
            onPrimaryContainer = blend(brand, Color(0xFF0F172A), 0.75f),
            secondary = blend(brand, Color(0xFF4B5563), 0.35f),
            onSecondary = Color.White,
            background = LightPageBackground,
            onBackground = Color(0xFF111827),
            surface = Color.White,
            onSurface = Color(0xFF111827),
            surfaceVariant = Color(0xFFF8FAFC),
            onSurfaceVariant = Color(0xFF4B5563),
            outline = Color(0xFF0F172A).copy(alpha = 0.14f),
            outlineVariant = Color(0xFF0F172A).copy(alpha = 0.085f),
            error = Color(0xFFDC2626),
            onError = Color.White,
        )
    }

    val baseContext = LocalContext.current
    val localizedContext = remember(baseContext, appearance.language) {
        ShellPrefs.localizedContext(baseContext)
    }
    val layoutDirection = if (ShellPrefs.isRtl(appearance.language)) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalLayoutDirection provides layoutDirection,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography(),
            content = content,
        )
    }
}

@Composable
fun XiaoyuBrandMark(
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    val path = remember {
        PathParser().parsePathString(XIAOYU_LOGO_PATH).toPath().apply {
            transform(Matrix().apply { translate(-88f, -112f) })
        }
    }
    Canvas(modifier = modifier) {
        val scale = minOf(size.width / 920f, size.height / 800f)
        val dx = (size.width - 920f * scale) / 2f
        val dy = (size.height - 800f * scale) / 2f
        withTransform({
            translate(dx, dy)
            scale(scale, scale, Offset.Zero)
        }) {
            drawPath(path = path, color = tint)
        }
    }
}

fun parseHexColor(hex: String, fallback: Color): Color {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return fallback
    val value = clean.toLongOrNull(16) ?: return fallback
    return Color((0xFF000000L or value).toInt())
}

private fun blend(foreground: Color, background: Color, fgRatio: Float): Color {
    val bgRatio = 1f - fgRatio
    return Color(
        red = foreground.red * fgRatio + background.red * bgRatio,
        green = foreground.green * fgRatio + background.green * bgRatio,
        blue = foreground.blue * fgRatio + background.blue * bgRatio,
        alpha = 1f,
    )
}

private const val XIAOYU_LOGO_PATH =
    "M758.5,661.6A6.8,6.8 0,0 1,765.7 654.5a129.6,129.6 0,0 0,-7.2 -259.1L694,395.4a6.8,6.8 0,0 1,-7.2 -7.2l-2.9,-22.9a170.2,170.2 0,0 0,-338.4 0l-2.9,21.5a6.8,6.8 0,0 1,-7.2 7.2l-21.5,1.4c-65.9,2.9 -117.6,61.5 -117.6,128.8A131.4,131.4 0,0 0,319.8 654.5a6.8,6.8 0,0 1,7.2 7.2v53a6.8,6.8 0,0 1,-7.2 7.2,197.4 197.4,0 0,1 -38.7,-389.4 238.6,238.6 0,0 1,464.5 -4.3h12.9a196.9,196.9 0,0 1,7.2 393.6,6.8 6.8 0,0 1,-7.2,-7.2v-53zM637.2,509.5a38,38 0,0 1,-76 0c0,-25.8 38.7,-64.4 38.7,-64.4s37.3,38.6 37.3,64.4zM496.7,615.5a55,55 0,0 1,-56 55.8,56.3 56.3,0 0,1 -57.3,-55.8c0,-38.6 57.3,-95.9 57.3,-95.9s55.9,57.2 55.9,95.9zM688.9,774.3a93.2,93.2 0,0 1,-186.4 0c0,-63 93.2,-147.4 93.2,-147.4s93.2,84.4 93.2,147.4z"
