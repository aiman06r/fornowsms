package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.IconArt
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.line
import com.dhananjaytech.messages.design.icon.picture
import com.dhananjaytech.messages.design.text.asTextSize
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.AvatarShape
import com.dhananjaytech.messages.design.theme.IconStyle
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.design.theme.mixInto

private val personColors = listOf(
    Color(0xFF4F7EC4), Color(0xFFB0467F), Color(0xFF0E8F8E), Color(0xFFC2571A), Color(0xFF6E62D9), Color(0xFF2C7A39), Color(0xFF9A5B00),
)

/** The same colour for the same person every time. */
fun personColor(name: String): Color = personColors[Math.floorMod(name.trim().lowercase().hashCode(), personColors.size)]

private val Spaces = Regex("\\s+")

/** Up to two letters for a name; null for a number or an empty name. */
fun initials(name: String): String? {
    val words = name.trim().split(Spaces).filter { it.isNotEmpty() && Character.isLetter(it.codePointAt(0)) }
    if (words.isEmpty()) return null
    return words.take(2).joinToString("") { word -> String(Character.toChars(word.codePointAt(0))).uppercase() }
}

/**
 * The square tile at the start of a row. A category shows its 3D icon on SpendSense's colour, a settings tile shows
 * itself, and a line icon sits on a soft tint of [color].
 */
@Composable
fun IconTile(icon: IconRef, modifier: Modifier = Modifier, color: Color = Color.Unspecified, size: Dp = 40.dp) {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.tile(size)
    val style = AppTheme.spec.iconStyle
    val thin = if (style != IconStyle.Line) null else when (icon) {
        is IconRef.Tile -> icon.tile.line
        is IconRef.Category -> icon.category.line
        is IconRef.Line -> icon.image
    }
    if (thin != null) return Box(modifier.size(size).tileSurface(shape, null) { colors.line }, Alignment.Center) { AppIcon(LineIcons.plain(thin), size = size * 0.52f) }
    when (icon) {
        is IconRef.Tile -> Image(painterResource(icon.tile.image), null, modifier.size(size).clip(shape).inAccent(style == IconStyle.OneColour))
        is IconRef.Category -> CategoryTile(icon.category, modifier, size, color)
        is IconRef.Line -> {
            val tones = { colors.tones(if (color == Color.Unspecified || style == IconStyle.OneColour) colors.accentTone else color) }
            Box(modifier.size(size).tileSurface(shape, { tones().soft }, { tones().line }), Alignment.Center) {
                AppIcon(icon.image, { tones().ink }, size = size * 0.52f)
            }
        }
    }
}

@Composable
private fun CategoryTile(category: CategoryIcon, modifier: Modifier, size: Dp, color: Color) {
    val colors = AppTheme.colors
    val one = AppTheme.spec.iconStyle == IconStyle.OneColour
    val base = if (color == Color.Unspecified) category.color else color
    // The picture's own ground, or a tint of the colour that the user chose for this category.
    val fill = { if (one) colors.tones(colors.accentTone).soft else if (base != category.color) colors.tones(base).soft else colors.byNight(category.lightTile, category.darkTile) }
    Box(modifier.size(size).tileSurface(AppTheme.shapes.picture(size, person = false), fill) { colors.tones(if (one) colors.accentTone else base).line }, Alignment.Center) {
        Image(picture(category), null, Modifier.inAccent(one).size(size * if (AppTheme.spec.avatarShape == AvatarShape.Mixed || AppTheme.spec.avatarShape == AvatarShape.Rounded) 0.82f else 0.72f), contentScale = ContentScale.Fit)
    }
}

/**
 * The 32 dp tile of a settings row: SpendSense's own tile art, or a white line icon on a solid [color]. A light colour
 * gets darker, so the icon is white on every tile.
 */
@Composable
fun SolidTile(icon: IconRef, modifier: Modifier = Modifier, color: Color = AppTheme.colors.accentTone, size: Dp = 32.dp) {
    val style = AppTheme.spec.iconStyle
    if (icon is IconRef.Tile || style == IconStyle.Line) return IconTile(icon, modifier, size = size)
    if (style == IconStyle.OneColour && color != AppTheme.colors.accentTone) return SolidTile(icon, modifier, size = size)
    val shape = AppTheme.shapes.tile(size)
    val ground = remember(color) { tileGround(color) }
    Box(
        modifier.size(size).drawWithCache {
            val outline = shape.createOutline(this.size, layoutDirection, this)
            val brush = Brush.verticalGradient(listOf(tileTop(ground), ground))
            onDrawBehind { drawOutline(outline, brush) }
        },
        Alignment.Center,
    ) { AppIcon(icon, size = size * 0.56f, tint = Color.White) }
}

/** The light upper end of a [SolidTile]. */
internal fun tileTop(ground: Color) = ground.mixInto(Color.White, 0.84f)

/** [color], dark enough for a white icon (3 to 1) also at the light end of the tile. */
internal fun tileGround(color: Color): Color {
    var share = 1f
    var out = color
    while (contrast(Color.White, tileTop(out)) < 3f && share > 0.1f) {
        share -= 0.03f
        out = color.mixInto(Color.Black, share)
    }
    return out
}

/** A picture in shades of the accent: its light and dark stay, its own colours go. */
@Composable
private fun Modifier.inAccent(on: Boolean): Modifier {
    if (!on) return this
    val colors = AppTheme.colors
    val paint = remember { Paint() }
    return drawWithContent {
        val low = colors.accentTone.mixInto(Color.Black, 0.72f)
        val high = Color.White
        fun row(from: Float, to: Float) = floatArrayOf(0.30f * (to - from), 0.59f * (to - from), 0.11f * (to - from), 0f, from * 255f)
        paint.colorFilter = ColorFilter.colorMatrix(ColorMatrix(row(low.red, high.red) + row(low.green, high.green) + row(low.blue, high.blue) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), paint)
            drawContent()
            canvas.restore()
        }
    }
}

/** With no [fill] only the edge is drawn. */
private fun Modifier.tileSurface(shape: Shape, fill: (() -> Color)?, edge: () -> Color): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val line = 1.dp.toPx()
    val pen = Stroke(line)
    onDrawBehind {
        if (fill == null) return@onDrawBehind drawOutline(outline, edge(), style = pen)
        drawOutline(outline, edge())
        val sx = (size.width - 2 * line) / size.width
        val sy = (size.height - 2 * line) / size.height
        drawContext.transform.let { transform ->
            drawContext.canvas.save()
            transform.scale(sx, sy, center)
            drawOutline(outline, fill())
            drawContext.canvas.restore()
        }
    }
}

/** A person: photo, or initials, or a figure for a plain number. */
@Composable
fun Avatar(name: String, modifier: Modifier = Modifier, size: Dp = 40.dp, photo: ImageBitmap? = null, group: Boolean = false, color: Color = personColor(name)) {
    val colors = AppTheme.colors
    val style = AppTheme.spec.iconStyle
    val tones = { colors.tones(if (style == IconStyle.OneColour) colors.accentTone else color) }
    val ink = { if (style == IconStyle.Line) colors.ink else tones().ink }
    val shape = AppTheme.shapes.picture(size, person = true)
    Box(
        modifier.size(size).clearAndSetSemantics { }.tileSurface(shape, if (style == IconStyle.Line) null else ({ tones().soft })) { if (style == IconStyle.Line) colors.line else tones().line }.clip(shape),
        Alignment.Center,
    ) {
        val letters = remember(name) { initials(name) }
        when {
            photo != null -> Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            group -> AppIcon(LineIcons.Users, ink, size = size * 0.52f)
            letters == null -> AppIcon(LineIcons.User, ink, size = size * 0.52f)
            else -> {
                // The circle does not grow with the text, so its letters must not either.
                AppText(letters, ink, style = AppTheme.type.bodyStrong.copy(fontSize = (size * 0.34f).coerceAtLeast(11.dp).asTextSize()), maxLines = 1)
            }
        }
    }
}

/** Unread mark: a dot, or a number when there is more than one. */
@Composable
fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    if (count <= 0) return
    val radius: (androidx.compose.ui.graphics.drawscope.DrawScope) -> CornerRadius = { CornerRadius(it.size.height / 2) }
    if (count == 1) {
        Box(modifier.size(9.dp).drawWithCache { onDrawBehind { drawRoundRect(colors.accent, cornerRadius = radius(this)) } })
    } else {
        Box(
            modifier
                .defaultMinSize(19.dp.withText(), 19.dp.withText())
                .drawWithCache { onDrawBehind { drawRoundRect(colors.accent, cornerRadius = radius(this)) } }
                .padding(horizontal = 6.dp, vertical = 1.dp),
            Alignment.Center,
        ) {
            AppText(if (count > 99) "99+" else count.toString(), { colors.onAccent }, style = AppTheme.type.section, maxLines = 1)
        }
    }
}

/** A round mark that shows whether a row is picked. It takes 44 dp and draws 24. */
@Composable
fun SelectCircle(selected: Boolean, modifier: Modifier = Modifier, place: Dp = 44.dp) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val on = androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1f else 0f, motion.spring(com.dhananjaytech.messages.design.motion.Springs.Pop), label = "select",
    )
    val check = remember { IconArt.of(LineIcons.Check) }
    Box(
        modifier.size(place).drawWithCache {
            val r = 12.dp.toPx()
            val line = 2.dp.toPx()
            val mark = 16.dp.toPx()
            onDrawBehind {
                val t = on.value.coerceIn(0f, 1.2f)
                drawCircle(colors.inkSoft.copy(alpha = 0.8f * (1f - t.coerceAtMost(1f))), r - line / 2, style = Stroke(line))
                if (t > 0f) {
                    drawCircle(colors.accent, r * t.coerceAtMost(1.12f), alpha = t.coerceAtMost(1f))
                    val s = mark * t
                    check?.draw(this, colors.onAccent, s, center.x - s / 2, center.y - s / 2)
                }
            }
        },
    )
}

/** The colours of solid tiles and swipe actions, for white icons. They stay the same in every theme. */
object TileTint {
    val Blue = Color(0xFF2F6BDE)
    val DeepBlue = Color(0xFF2F62A8)
    val Sky = Color(0xFF4F7EC4)
    val Teal = Color(0xFF0E8F8E)
    val Green = Color(0xFF147538)
    val Gold = Color(0xFFB7791F)
    val Orange = Color(0xFFC2571A)
    val Red = Color(0xFFC0271B)
    val Wine = Color(0xFFA3263F)
    val Pink = Color(0xFFB0467F)
    val Violet = Color(0xFF5A48E0)
    val Purple = Color(0xFF6243BE)
    val Brown = Color(0xFF8A5A2B)
    val Grey = Color(0xFF6B7080)
}

/** The warm browns of orders and parcels. A delivery is never in the purple of Shopping. */
object OrdersColor {
    /** The Orders category: its tile, and a delivery code in a list row. */
    val Category = Color(0xFF8A5A2B)

    /** The steps of a parcel. */
    val Steps = Color(0xFFC2571A)

    /** The ticket with the delivery code, and its round Copy. */
    val Ticket = Color(0xFFC2520D)
}
