package com.dhananjaytech.messages.chat.write

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Picture
import com.dhananjaytech.messages.chat.common.rememberCue
import com.dhananjaytech.messages.chat.common.rememberPicture
import com.dhananjaytech.messages.chat.talk.hiddenWhenShared
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.pressScale
import com.dhananjaytech.messages.design.component.reach
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.sendsOff
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.mayHoldCode

/**
 * The writing row: plus, text, the SIM and send. [onSendLater] is offered on a long press of send. [textPlace] tells
 * where the text is on the screen, so a sent message can lift off from there.
 */
@Composable
internal fun ComposerBar(
    composer: Composer, sims: List<Sim>, sim: Sim?, cost: (String) -> SendCost, enterSends: Boolean,
    onSend: () -> Unit, onSim: () -> Unit, modifier: Modifier = Modifier,
    onAttach: (() -> Unit)? = null, onSendLater: (() -> Unit)? = null, chosenTime: String? = null,
    /** The SIM that the newest message of the other side came on. */
    cameOn: SimId? = null,
    /** For several people: one group MMS or one SMS to each, and the tap that changes it. */
    group: GroupSend? = null,
    focus: FocusRequester = remember { FocusRequester() }, textPlace: (Rect) -> Unit = {},
    /** The message is on its way out: nothing in it changes any more. */
    frozen: Boolean = false,
    /** A file that could not be copied is tapped, and a file is removed. */
    onCopyAgain: (Attachment) -> Unit = {}, onRemoved: (Attachment) -> Unit = {},
) {
    val context = LocalContext.current
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val window = LocalWindowInfo.current.containerDpSize
    val narrow = window.width <= 360.dp || AppTheme.bigText
    val shape = RoundedCornerShape(26.dp)
    val send by rememberUpdatedState(onSend)
    val writes by remember { derivedStateOf { composer.hasContent } }
    val secret by remember(composer) { derivedStateOf { composer.box.text.mayHoldCode() } }
    val empty by remember(composer) { derivedStateOf { composer.box.text.isEmpty() } }
    // From the second line of text on the SIM moves up and the text gets its place too; back when the words fit beside it
    // again. It is known before the page is laid out, so no letter is drawn in one line first and then in another.
    var beside by remember(window.width) { mutableIntStateOf(0) }
    val measurer = rememberTextMeasurer(1)
    val writing = AppTheme.type.bubble
    val tall by remember(composer, measurer, writing, window.width) {
        derivedStateOf {
            val text = composer.box.text
            beside > 0 && (text.length > SurelyTall || measurer.measure(text.toString(), writing, constraints = Constraints(maxWidth = beside)).lineCount > 1)
        }
    }
    val otherLine = rememberCue(writes && sim != null && cameOn != null && cameOn != sim.id && sims.any { it.id == cameOn }, 220, editing = true, key = sim?.id?.value)
    val chip: (@Composable (Modifier, Boolean) -> Unit)? = if (sims.isEmpty() || sims.size == 1 && sim != null) null else { place, short -> SimChip(sim, sims, onSim, place, short, otherLine, swaps = sims.size == 2 && sim != null) }
    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp)) {
        if (chosenTime != null) TimeChip(chosenTime, onSendLater ?: {}, { if (!frozen) composer.sendAt = null })
        Column(
            Modifier.fillMaxWidth()
                .dropShadow(shape, Shadow(18.dp, colors.shadow.copy(alpha = if (colors.isDark) 0.40f else 0.10f), offset = DpOffset(0.dp, 6.dp)))
                .cardSurface(shape, colors.card).clip(shape)
                // The writing row stays where it is; the card grows and shrinks at its top.
                .animateContentSize(motion.tween(140), Alignment.BottomStart),
        ) {
            val full by remember(composer) { derivedStateOf { composer.phoneFull } }
            if (full) AppText(
                stringResource(R.string.chat_not_sent_full), Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                AppTheme.type.label, colors.error,
            )
            if (composer.files.isNotEmpty()) FilesRow(composer.files, composer.uncopied, { if (!frozen) onCopyAgain(it) }) {
                if (!frozen && composer.files.remove(it)) {
                    SharedFiles(context).drop(listOf(it))
                    onRemoved(it)
                }
            }
            if (sims.isEmpty()) AppText(stringResource(R.string.chat_no_sim), Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp), AppTheme.type.section, colors.error)
            // While preparing a scheduled message show the full SIM name, even on a one-SIM phone.
            val above = tall || chosenTime != null
            CostLine(composer, cost, group, when {
                above && chip != null -> ({ chip(Modifier, false) })
                chosenTime != null && sim != null -> ({ SimTag(sim.style, short = false) })
                else -> null
            })
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.Bottom) {
                if (onAttach != null) RowButton(LineIcons.Plus, stringResource(R.string.chat_attach), onAttach)
                else if (onSendLater != null) RowButton(LineIcons.Clock, stringResource(R.string.chat_send_later), onSendLater)
                val hint = stringResource(DesignR.string.common_message)
                BasicTextField(
                    composer.box,
                    Modifier.weight(1f).hiddenWhenShared(secret).align(Alignment.CenterVertically).padding(start = 4.dp, end = 6.dp, top = 2.dp, bottom = 2.dp).focusRequester(focus)
                        .semantics { contentDescription = hint }
                        .onPreviewKeyEvent { event ->
                            // A keyboard with keys: Enter sends when the user chose that; Shift and Enter is always a new line.
                            val sends = enterSends && (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed
                            if (sends && event.type == KeyEventType.KeyDown) send()
                            sends
                        },
                    readOnly = frozen, textStyle = AppTheme.type.bubble.copy(color = colors.ink),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (enterSends) ImeAction.Send else ImeAction.Default),
                    onKeyboardAction = { default -> if (enterSends) send() else default() },
                    lineLimits = TextFieldLineLimits.MultiLine(1, if (window.height < 480.dp) 2 else 6),
                    onTextLayout = { result -> if (!tall) result()?.let { beside = it.layoutInput.constraints.maxWidth } },
                    cursorBrush = SolidColor(colors.accent),
                    decorator = { field ->
                        // A tap anywhere in the row starts writing.
                        Box(Modifier.heightIn(min = 48.dp).padding(vertical = 8.dp), Alignment.CenterStart) {
                            Box(Modifier.onGloballyPositioned { textPlace(it.boundsInRoot()) }) {
                                if (empty) AppText(hint, style = AppTheme.type.bubble, color = colors.inkSoft, maxLines = 1)
                                field()
                            }
                        }
                    },
                )
                if (chip != null && !above) chip(Modifier.padding(end = 10.dp, bottom = 10.dp), narrow && sim != null)
                SendButton({ composer.hasContent }, composer.sends, chosenTime != null, onSend, onSendLater)
            }
        }
    }
}

@Composable
private fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.padding(bottom = 6.dp).smallTap(press = 0.92f, onClick = onClick).size(40.dp).semantics { contentDescription = label }, Alignment.Center) {
        AppIcon(icon, size = 22.dp, tint = AppTheme.colors.inkSoft)
    }
}

@Composable
private fun SendButton(ready: () -> Boolean, sent: Int, later: Boolean, onSend: () -> Unit, onSendLater: (() -> Unit)?) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val on by remember { derivedStateOf(ready) }
    val scale = animateFloatAsState(if (on) 1f else 0.84f, motion.spring(Springs.Press), label = "arrow")
    // With the first letter the accent grows from the middle.
    val grown = animateFloatAsState(if (on) 1f else 0f, motion.spring(Springs.Press), label = "disc")
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val label = stringResource(if (later) R.string.chat_schedule else R.string.chat_send)
    Box(
        Modifier.padding(bottom = 6.dp)
            .reach(Modifier.tap(source = source, enabled = on, haptic = false, ink = false, onLongClick = onSendLater, longLabel = stringResource(R.string.chat_send_later), onClick = onSend))
            .pressScale(source, 0.9f).size(40.dp)
            .semantics { contentDescription = label }
            .drawBehind {
                val full = grown.value.coerceIn(0f, 1f)
                drawCircle(colors.trackStrong)
                if (full > 0f) drawCircle(colors.accent, size.minDimension / 2 * full)
            },
        Alignment.Center,
    ) {
        // It turns white as the disc grows under it: white on the grey disc cannot be seen.
        AppIcon(
            if (later) LineIcons.Clock else LineIcons.Send, { lerp(colors.inkSoft, colors.onAccent, (grown.value * 1.6f - 0.3f).coerceIn(0f, 1f)) },
            Modifier.sendsOff(sent).graphicsLayer { scaleX = scale.value; scaleY = scale.value }, 19.dp,
        )
    }
}

/** One group MMS for all, or one SMS to each person. [setting] = the rule in Settings; [onSwap] changes it for this page only. */
@Immutable
internal class GroupSend(val setting: Boolean, val onSwap: () -> Unit)

/** So many letters need a second line beside the SIM on every screen. They are not measured. */
private const val SurelyTall = 400

private const val NearEnd = 20

/** The letters that are left count only near the end of an SMS. Before that every letter gives the same answer, and nothing is drawn again. */
private fun SendCost.rounded() = if (smsParts == 1 && charsLeftInPart > NearEnd) copy(charsLeftInPart = NearEnd + 1) else this

/**
 * "24 left, 2 SMS": only near the end of a part, or when the text needs more than one. For several people it also says how
 * the message goes, and a long text has its SIM here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CostLine(composer: Composer, cost: (String) -> SendCost, group: GroupSend?, sim: (@Composable () -> Unit)?) {
    val now by remember(cost, group?.setting) { derivedStateOf { if (composer.hasContent) cost(composer.text).rounded() else null } }
    val parts = now?.takeIf { !it.asMms }?.smsParts ?: 1
    val split = rememberCue(parts > 1, 180, editing = true)
    val several = group?.takeIf { now != null && composer.files.isEmpty() }
    val it = now
    SideEffect { composer.saysMms = it?.asMms.takeIf { several != null } }
    val text = when {
        it == null || it.asMms && several != null -> null
        it.asMms -> stringResource(R.string.chat_as_mms)
        // The button already says how many SMS each person gets.
        it.smsParts > 1 && several != null -> pluralStringResource(R.plurals.chat_chars_left, it.charsLeftInPart, it.charsLeftInPart)
        it.smsParts > 1 -> stringResource(R.string.chat_left_parts, it.charsLeftInPart, pluralStringResource(R.plurals.chat_sms_parts, it.smsParts, it.smsParts))
        it.charsLeftInPart <= NearEnd -> pluralStringResource(R.plurals.chat_chars_left, it.charsLeftInPart, it.charsLeftInPart)
        else -> null
    }
    if (text == null && several == null && sim == null) return
    val color = AppTheme.colors.accentTone
    // One short rule that breaks into as many pieces as there are SMS.
    val rule = Modifier.drawBehind {
        if (parts < 2) return@drawBehind
        val pieces = parts.coerceAtMost(6)
        val line = 2.dp.toPx()
        val piece = 20.dp.toPx() / pieces
        val gap = split.size(0f, 2f, 6f, 4f).dp.toPx()
        repeat(pieces) { i ->
            val end = i * (piece + gap)
            drawRect(color, Offset(if (layoutDirection == LayoutDirection.Rtl) end else size.width - end - piece, size.height - line), Size(piece, line), split.alpha)
        }
    }
    FlowRow(Modifier.fillMaxWidth().padding(start = if (sim == null) 18.dp else 10.dp, end = 18.dp, top = 10.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        sim?.invoke()
        if (several != null && it != null) {
            val way = if (it.asMms) stringResource(R.string.chat_group_mms) else pluralStringResource(R.plurals.chat_sms_each, it.smsParts, it.smsParts)
            // No button where a tap would change nothing.
            GroupWay(way, several.onSwap.takeIf { _ -> !it.fixedMms })
        }
        if (text == null) return@FlowRow
        Spacer(Modifier.weight(1f))
        AppText(text, rule.padding(bottom = 6.dp), AppTheme.type.meta, AppTheme.colors.inkSoft, maxLines = 1)
    }
}

/** How a message to several people goes. Without [onSwap] it is only said, not offered. */
@Composable
private fun GroupWay(text: String, onSwap: (() -> Unit)?) {
    val color = if (onSwap != null) AppTheme.colors.accentTone else AppTheme.colors.inkSoft
    val press = if (onSwap != null) Modifier.smallTap(stringResource(R.string.chat_change), onClick = onSwap) else Modifier
    Row(press.heightIn(min = if (onSwap != null) 48.dp else 32.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        AppText(text, style = AppTheme.type.label, color = color, maxLines = 1)
        if (onSwap != null) AppIcon(LineIcons.Swap, size = 14.dp, tint = color)
    }
}

@Composable
private fun TimeChip(text: String, onChange: () -> Unit, onClear: () -> Unit) {
    val colors = AppTheme.colors
    Row(
        Modifier.padding(vertical = 6.dp).drawBehind { drawRoundRect(colors.accentSoft, cornerRadius = CornerRadius(size.height / 2)) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false).smallTap(stringResource(R.string.chat_change_time), onClick = onChange).heightIn(min = 48.dp).padding(start = 14.dp, end = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            AppIcon(LineIcons.Clock, size = 17.dp, tint = colors.onAccentSoft)
            AppText(text, style = AppTheme.type.label, color = colors.onAccentSoft)
        }
        val clear = stringResource(R.string.chat_send_now_instead)
        Box(Modifier.smallTap(onClick = onClear).size(48.dp).semantics { contentDescription = clear }, Alignment.Center) { AppIcon(LineIcons.Close, size = 16.dp, tint = colors.onAccentSoft) }
    }
}

@Composable
private fun FilesRow(files: List<Attachment>, uncopied: List<Attachment>, onAgain: (Attachment) -> Unit, onRemove: (Attachment) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp), Arrangement.spacedBy(8.dp)) {
        files.forEach { FileChip(it, if (it in uncopied) ({ onAgain(it) }) else null) { onRemove(it) } }
    }
}

/** [onAgain]: the file could not be copied, and a tap tries again. */
@Composable
private fun FileChip(file: Attachment, onAgain: (() -> Unit)?, onRemove: () -> Unit) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val visual = file.mime.startsWith("image/") || file.mime.startsWith("video/")
    val name = file.name ?: stringResource(DesignR.string.common_file)
    val remove = stringResource(DesignR.string.common_remove_named, name)
    Box(Modifier.clip(shape).drawBehind { drawRect(colors.track) }) {
        if (onAgain != null) {
            Row(Modifier.tap(onClick = onAgain).heightIn(min = 84.dp).widthIn(max = 220.dp).padding(start = 12.dp, end = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                AppIcon(LineIcons.Alert, tint = colors.inkSoft)
                Column {
                    AppText(name, style = AppTheme.type.value, maxLines = 2)
                    AppText(stringResource(DesignR.string.common_try_again), style = AppTheme.type.label)
                }
            }
        } else if (visual) {
            val picture = rememberPicture(file.uri, 84.dp, video = file.mime.startsWith("video/"))
            Box(Modifier.size(84.dp).semantics { contentDescription = name }, Alignment.Center) {
                if (picture is Picture.Ready) Image(picture.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else AppIcon(if (file.mime.startsWith("video/")) LineIcons.Play else LineIcons.Image, tint = colors.inkSoft)
            }
        } else {
            Row(Modifier.heightIn(min = 84.dp).widthIn(max = 220.dp).padding(start = 12.dp, end = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                AppIcon(if (file.mime.contains("vcard")) LineIcons.User else LineIcons.File, tint = colors.inkSoft)
                AppText(name, style = AppTheme.type.value, maxLines = 2)
            }
        }
        Box(Modifier.align(Alignment.TopEnd).size(48.dp).tap(ink = false, onClick = onRemove).semantics { contentDescription = remove }, Alignment.Center) {
            Box(Modifier.size(24.dp).drawBehind { drawCircle(Color.Black.copy(alpha = 0.62f)) }, Alignment.Center) { AppIcon(LineIcons.Close, size = 14.dp, tint = Color.White) }
        }
    }
}
