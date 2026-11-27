// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.ui.botanical

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import androidx.core.graphics.ColorUtils
import com.ichi2.anki.R
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.settings.enums.DayTheme
import com.ichi2.themes.Themes

internal data class BotanicalColors(
    val page: Int,
    val text: Int,
    val secondary: Int,
    val accent: Int,
    val onAccent: Int,
    val outline: Int,
    val utility: Int,
    val onUtility: Int,
    val ink: Int,
    val night: Boolean,
    val eink: Boolean,
)

internal object BotanicalTheme {
    fun colors(context: Context): BotanicalColors {
        if (Themes.currentTheme == DayTheme.EINK) {
            return BotanicalColors(
                Color.WHITE,
                Color.BLACK,
                Color.DKGRAY,
                Color.BLACK,
                Color.WHITE,
                Color.BLACK,
                Color.WHITE,
                Color.BLACK,
                Color.TRANSPARENT,
                false,
                true,
            )
        }
        val background = TypedValue()
        val dark =
            Themes.isNightTheme || (
                context.theme.resolveAttribute(android.R.attr.colorBackground, background, true) &&
                    background.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT &&
                    ColorUtils.calculateLuminance(background.data) < .2
            )
        // Leave the ink out when the user explicitly disabled decorative backgrounds.
        val showInk = context.sharedPrefs().getBoolean(context.getString(R.string.pref_deck_picker_background_key), true)
        return BotanicalColors(
            page = if (dark) 0xff191813.toInt() else 0xfffffcf5.toInt(),
            text = if (dark) 0xfff2eedf.toInt() else 0xff242219.toInt(),
            secondary = if (dark) 0xffc2bca9.toInt() else 0xff625d51.toInt(),
            accent = 0xffffd84d.toInt(),
            onAccent = 0xff29251b.toInt(),
            outline = if (dark) 0xffd5b963.toInt() else 0xff795900.toInt(),
            utility = if (dark) 0xff263e48.toInt() else 0xffdcecf8.toInt(),
            onUtility = if (dark) 0xffcbe4f4.toInt() else 0xff31566b.toInt(),
            ink =
                if (!showInk) {
                    Color.TRANSPARENT
                } else if (dark) {
                    0x36c2bca9
                } else {
                    0x55736d58
                },
            night = dark,
            eink = false,
        )
    }
}
