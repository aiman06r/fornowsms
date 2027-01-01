package com.dhananjaytech.messages.look.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.DetailHeader
import com.dhananjaytech.messages.design.component.HeaderStub
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.settings.ChatWallpaper

/** A tapped sample, opened inside the preview: a chat for people, a page with a big figure for companies. */
@Composable
internal fun OpenedSample(sample: Sample, options: PreviewOptions, wallpaper: ChatWallpaper, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val name = stringResource(sample.name)
    if (sample.icon == null) {
        ChatSample(name, options, wallpaper, modifier, onBack)
        return
    }
    val colors = AppTheme.colors
    var copied by rememberSaveable { mutableStateOf(false) }
    val fact = sample.fact
    val colour = if (fact is Fact.Code) colors.accentTone else sample.colour
    Column(modifier.verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
        RoundButton(LineIcons.Back, stringResource(R.string.look_back_to_list), onBack, Modifier.padding(vertical = 4.dp))
        DetailHeader(
            hero = when (fact) {
                is Fact.Code -> options.code(fact.code)
                is Fact.Sum -> stringResource(fact.text)
                null -> name
            },
            name = name.takeIf { fact != null },
            color = colour,
            stub = HeaderStub(stringResource(DesignR.string.common_today), options.time(sample.at), sample.icon, name),
            heroColor = when ((fact as? Fact.Sum)?.kind) {
                Money.Out -> colors.moneyOut
                Money.In -> colors.moneyIn
                else -> androidx.compose.ui.graphics.Color.Unspecified
            },
            smallHero = fact == null,
        )
        if (fact is Fact.Code) CopyChip(
            options.code(fact.code), colors.accent, { copied = !copied }, Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally), copied, large = true,
        )
        AppCard(Modifier.padding(top = 12.dp)) {
            AppText(stringResource(sample.text), Modifier.fillMaxWidth().padding(14.dp), AppTheme.type.body)
            options.sim(sample, true)?.let { sim -> SettingRow(stringResource(DesignR.string.common_sim), divider = true, trailing = { SimTag(sim) }) }
        }
    }
}
