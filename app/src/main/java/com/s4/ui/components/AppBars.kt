/*
 * Copyright (C) 2026 The S4 project contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.s4.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.s4.R
import com.s4.navigation.Routes
import com.s4.ui.icons.RestoreIcon
import com.s4.ui.icons.SettingsSlidersIcon
import com.s4.ui.icons.SplitIcon
import com.s4.ui.theme.S4Motion
import com.s4.ui.theme.S4Theme
import com.s4.ui.theme.S4Type
import com.s4.ui.theme.pressScale

/** Header bar: the S4 tile, the app name and, where it applies, settings. */
@Composable
fun S4HeaderBar(
    showSettings: Boolean = true,
    onSettingsClick: (() -> Unit)? = null,
) {
    val colors = S4Theme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.paper)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
                    .background(colors.brandTile, MaterialTheme.shapes.small)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = S4Type.brand,
                    color = colors.onBrandTile,
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.header_brand_title),
                    style = S4Type.rowTitle,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.header_brand_subtitle),
                    style = S4Type.meta,
                    color = colors.ink2,
                )
            }

            if (showSettings && onSettingsClick != null) {
                IconButton(
                    onClick = onSettingsClick,
                    modifier = Modifier.size(48.dp).testTag("settingsButton"),
                ) {
                    Icon(
                        imageVector = SettingsSlidersIcon,
                        contentDescription = stringResource(R.string.nav_settings),
                        tint = colors.ink,
                    )
                }
            }
        }
    }
}

/** Bottom tab bar for Split and Restore. */
@Composable
fun S4BottomNavigationBar(selectedTab: String?, onSelect: (String) -> Unit) {
    val colors = S4Theme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.paper)
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .drawBehind {
                    drawLine(colors.hairline, Offset.Zero, Offset(size.width, 0f), 2.dp.toPx())
                }
                .padding(horizontal = 4.dp)
                .selectableGroup(),
        ) {
            Tab(
                label = stringResource(R.string.nav_split),
                icon = SplitIcon,
                selected = selectedTab == Routes.SPLIT,
                onClick = { onSelect(Routes.SPLIT) },
                modifier = Modifier.testTag("tabSplit"),
            )
            Tab(
                label = stringResource(R.string.nav_restore),
                icon = RestoreIcon,
                selected = selectedTab == Routes.RESTORE,
                onClick = { onSelect(Routes.RESTORE) },
                modifier = Modifier.testTag("tabRestore"),
            )
        }
    }
}

/** One tab. The active one carries a spark diamond and a bold label, so it never rests on colour alone. */
@Composable
private fun RowScope.Tab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = S4Theme.colors
    val tint = if (selected) colors.ink else colors.ink2
    val spark by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(S4Motion.TAB_MILLIS),
        label = "tabSpark",
    )
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .weight(1f)
            .selectable(
                selected = selected,
                interactionSource = source,
                indication = ripple(bounded = false),
                role = Role.Tab,
                onClick = onClick,
            )
            .pressScale(source)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(6.dp).graphicsLayer { alpha = spark; rotationZ = 45f }.background(colors.spark))
        // The label beside it names the tab, so the icon adds nothing to the tree.
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(23.dp))
        Text(
            text = label,
            style = S4Type.tab.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold),
            color = tint,
        )
    }
}
