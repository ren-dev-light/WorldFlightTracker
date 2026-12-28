package com.ren.worldflighttracker.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import com.ren.worldflighttracker.domain.model.UiLanguage

val LocalUiLanguage = compositionLocalOf { UiLanguage.JA }

fun tr(lang: UiLanguage, ja: String, en: String): String =
    if (lang == UiLanguage.EN) en else ja

@Composable
@ReadOnlyComposable
fun tr(ja: String, en: String): String =
    if (LocalUiLanguage.current == UiLanguage.EN) en else ja
