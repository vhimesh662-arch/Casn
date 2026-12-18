package com.captionstudio.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.captionstudio.core.designsystem.icons.CaptionIcons
import com.captionstudio.core.designsystem.theme.StudioSpacing
import com.captionstudio.core.designsystem.theme.StudioTheme

/**
 * One caption option row. Feature modules map their engine state into this
 * presentation model so all screens describe the options the same friendly
 * way.
 */
data class EngineOption(
    val id: String,
    val name: String,
    val summary: String,
    val selected: Boolean,
    val selectable: Boolean,
    val recommended: Boolean,
    val warning: String? = null,
)

/**
 * Single-select list of caption options with recommendation badges and plain
 * language warnings for options that are not a good fit for this phone.
 */
@Composable
fun EngineOptionList(
    options: List<EngineOption>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    accentSoftColor: Color = MaterialTheme.colorScheme.primaryContainer,
) {
    val colors = StudioTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(StudioSpacing.sm),
    ) {
        options.forEach { option ->
            val shape = RoundedCornerShape(20.dp)
            val containerColor = when {
                option.selected -> accentSoftColor
                else -> colors.cardSurfaceElevated
            }
            val border = when {
                option.selected -> BorderStroke(1.5.dp, accentColor)
                else -> BorderStroke(1.dp, colors.cardBorder)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(containerColor)
                    .border(border, shape)
                    .selectable(
                        selected = option.selected,
                        enabled = option.selectable,
                        role = Role.RadioButton,
                        onClick = { onSelect(option.id) },
                    )
                    .padding(horizontal = StudioSpacing.md, vertical = StudioSpacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(StudioSpacing.xs),
                    ) {
                        Text(
                            text = option.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (option.recommended) {
                            InfoPill(
                                text = "Recommended",
                                containerColor = colors.positiveSoft,
                                contentColor = colors.positive,
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = option.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (option.warning != null) {
                        Spacer(Modifier.height(StudioSpacing.xs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(CaptionIcons.Info),
                                contentDescription = null,
                                tint = if (option.selectable) {
                                    accentColor
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = option.warning,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (option.selectable) {
                                    accentColor
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.width(StudioSpacing.xs))
                RadioButton(
                    selected = option.selected,
                    onClick = null,
                    enabled = option.selectable,
                    colors = RadioButtonDefaults.colors(selectedColor = accentColor),
                )
            }
        }
    }
}
