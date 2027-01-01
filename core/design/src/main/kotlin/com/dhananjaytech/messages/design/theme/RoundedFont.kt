@file:OptIn(ExperimentalTextApi::class)

package com.dhananjaytech.messages.design.theme

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.FontStyle as PhoneStyle
import android.graphics.fonts.FontVariationAxis
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.dhananjaytech.messages.design.R
import java.nio.ByteBuffer

// Rounded in the scripts of India too. Nunito has only Latin letters, so each weight of it gets the Baloo 2 family
// behind it (SIL Open Font License, the letters of one script in each file and lines as high as Nunito's, 0.8 MB together in the APK). Below
// Android 10 an app cannot do that, and those scripts keep the phone's own font.

private val scripts = listOf(
    R.font.baloo_devanagari, R.font.baloo_gujarati, R.font.baloo_bengali, R.font.baloo_kannada,
    R.font.baloo_malayalam, R.font.baloo_gurmukhi, R.font.baloo_tamil, R.font.baloo_telugu,
)

/** Nunito is drawn thinner than the other fonts: its 600 looks like their 500. So it takes the next weight. */
internal fun roundedWeight(weight: Int) = (weight + 100).coerceIn(400, 800)

internal fun rounded(weights: List<Int>, latinOnly: FontFamily): FontFamily =
    if (Build.VERSION.SDK_INT < 29) latinOnly else FontFamily(weights.map { RoundedFont(FontWeight(it)) })

private data class RoundedFont(override val weight: FontWeight) : AndroidFont(FontLoadingStrategy.Blocking, RoundedLoader, FontVariation.Settings()) {
    override val style: FontStyle get() = FontStyle.Normal
}

private object RoundedLoader : AndroidFont.TypefaceLoader {
    private val files = HashMap<Int, ByteBuffer>()

    override fun loadBlocking(context: Context, font: AndroidFont): Typeface? = if (Build.VERSION.SDK_INT < 29) null else build(context, font.weight.weight)

    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? = loadBlocking(context, font)

    @RequiresApi(29)
    private fun build(context: Context, weight: Int): Typeface {
        fun family(file: Int, wght: Int) = android.graphics.fonts.FontFamily.Builder(
            android.graphics.fonts.Font.Builder(bytes(context, file)).setWeight(weight).setSlant(PhoneStyle.FONT_SLANT_UPRIGHT)
                .setFontVariationSettings(arrayOf(FontVariationAxis("wght", wght.toFloat()))).build(),
        ).build()
        return Typeface.CustomFallbackBuilder(family(R.font.nunito, roundedWeight(weight)))
            .apply { scripts.forEach { addCustomFallback(family(it, weight.coerceIn(400, 800))) } }
            .setStyle(PhoneStyle(weight, PhoneStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
    }

    /** Every weight reads the same bytes. */
    private fun bytes(context: Context, file: Int): ByteBuffer = synchronized(files) {
        files.getOrPut(file) {
            val all = context.resources.openRawResource(file).use { it.readBytes() }
            ByteBuffer.allocateDirect(all.size).apply { put(all); rewind() }
        }
    }
}
