package com.threadmind.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.threadmind.app.R

@OptIn(ExperimentalTextApi::class)
private fun family(res: Int, vararg weights: FontWeight) = FontFamily(
    weights.map { Font(res, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

private val Jakarta = family(R.font.plus_jakarta_sans, FontWeight.SemiBold, FontWeight.Bold)
private val Inter = family(R.font.inter, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)

private val type = Typography().run {
    fun TextStyle.head() = copy(fontFamily = Jakarta, fontWeight = FontWeight.SemiBold)
    fun TextStyle.text() = copy(fontFamily = Inter)
    copy(
        headlineLarge = headlineLarge.head(), headlineMedium = headlineMedium.head(), headlineSmall = headlineSmall.head(),
        titleLarge = titleLarge.head(), titleMedium = titleMedium.head(), titleSmall = titleSmall.head(),
        bodyLarge = bodyLarge.text(), bodyMedium = bodyMedium.text(), bodySmall = bodySmall.text(),
        labelLarge = labelLarge.text(), labelMedium = labelMedium.text(), labelSmall = labelSmall.text(),
    )
}

/** Follows the phone's wallpaper colours, as Google Messages does. */
@Composable
fun ThreadMindTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        typography = type,
        content = content,
    )
}
