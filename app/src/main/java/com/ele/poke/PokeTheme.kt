package com.ele.poke

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 🌞 浅色主题颜色（白底为主，搭配温和的青色）
private val LightColors = lightColorScheme(
    primary = Color(0xFF00796B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB2DFDB),
    surface = Color(0xFFF5F5F5),       // 页面浅灰底色
    onSurface = Color(0xFF212121),     // 纯黑字
    surfaceVariant = Color(0xFFFFFFFF), // 卡片用纯白底
    onSurfaceVariant = Color(0xFF424242)
)

// 🌙 深色主题颜色（黑底为主，高端暗黑模式）
private val DarkColors = darkColorScheme(
    primary = Color(0xFF80CBC4),
    onPrimary = Color(0xFF004D40),
    primaryContainer = Color(0xFF00796B),
    surface = Color(0xFF121212),       // OLED 纯黑/暗黑底色
    onSurface = Color(0xFFE0E0E0),     // 浅白字
    surfaceVariant = Color(0xFF1E1E1E), // 卡片用深灰底色
    onSurfaceVariant = Color(0xFFB0B0B0)
)

@Composable
fun PokeAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(), // 🚨 关键：自动监听系统明暗设置
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}