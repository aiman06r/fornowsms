package com.dhananjaytech.messages.look.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.LookSteps
import com.dhananjaytech.messages.look.common.OptionTile
import com.dhananjaytech.messages.look.common.Tiles
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.SavedTheme

/** A saved look brings everything back but the app icon: changing that can close the app. */
private fun SavedTheme.on(now: LookSettings) = look.copy(appIcon = now.appIcon)

/** The new theme at the end, or in place of the one with the same name. */
internal fun List<SavedTheme>.saving(theme: SavedTheme): List<SavedTheme> {
    val at = indexOfFirst { it.name.equals(theme.name, ignoreCase = true) }
    return if (at < 0) this + theme else toMutableList().also { it[at] = theme }
}

/** The looks the user saved, and the buttons to save this one and to delete the chosen one. */
@Composable
internal fun SavedThemes(editor: Editor, toast: ToastState, steps: LookSteps, more: @Composable () -> Unit) {
    val look = editor.value.look
    val saved = editor.value.savedThemes
    val active = saved.firstOrNull { it.on(look) == look }
    var naming by rememberSaveable { mutableStateOf(false) }
    val undo = stringResource(DesignR.string.common_undo)
    val stored = stringResource(R.string.look_theme_saved)
    val gone = stringResource(R.string.look_theme_deleted)
    fun change(next: List<SavedTheme>, note: String) {
        editor.change({ toast.show(note, undo) { editor.change { it.copy(savedThemes = saved) } } }) { it.copy(savedThemes = next) }
    }
    if (saved.isNotEmpty()) {
        AppText(stringResource(R.string.look_my_themes), Modifier.padding(start = 6.dp, top = 6.dp).semantics { heading() }, AppTheme.type.label)
        Tiles(88.dp, gap = 6.dp, maxColumns = 6) {
            for (theme in saved) OptionTile(theme.name, theme == active, { steps.go(theme.name) { theme.on(it) } }) { Thumbnail(theme.look) }
        }
    }
    FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        if (active == null) SmallButton(stringResource(R.string.look_save_theme), { naming = true }, icon = LineIcons.Plus, soft = true)
        else SmallButton(stringResource(R.string.look_delete_theme), { change(saved - active, gone) }, icon = LineIcons.Trash, soft = true)
        more()
    }
    if (naming) {
        var name by rememberSaveable { mutableStateOf("") }
        val plain = stringResource(R.string.look_theme_n, saved.size + 1)
        AppDialog(
            stringResource(R.string.look_save_theme), { naming = false }, stringResource(DesignR.string.common_save),
            {
                naming = false
                change(saved.saving(SavedTheme(name.trim().ifEmpty { plain }, look)), stored)
            },
            cancel = stringResource(DesignR.string.common_cancel),
        ) {
            AppTextField(name, { name = it.take(24) }, plain, Modifier.fillMaxWidth(), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences))
        }
    }
}
