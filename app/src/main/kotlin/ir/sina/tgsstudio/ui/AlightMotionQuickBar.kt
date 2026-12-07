package ir.sina.tgsstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Compact Alight Motion-inspired action strip. It routes into the existing native
 * TGS Studio tools and panels; it does not create a parallel document model.
 */
@Composable
fun AlightMotionQuickBar(
    state: EditorState,
    onText: () -> Unit,
    onMedia: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .height(58.dp)
            .background(StudioColors.Background)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionItem(Ic.Text, tr("Text", "متن"), false, Modifier.weight(1f), onText)
        ActionItem(
            Ic.Shape,
            tr("Shape", "شکل"),
            state.tool in setOf(Tool.RECT, Tool.ELLIPSE, Tool.STAR, Tool.POLYGON),
            Modifier.weight(1f),
        ) {
            state.confirmToolSettings()
            state.tool = Tool.RECT
        }
        ActionItem(Ic.Svg, tr("Media", "رسانه"), false, Modifier.weight(1f), onMedia)
        ActionItem(
            Ic.Layers,
            tr("Layers", "لایه‌ها"),
            state.panel == PanelTab.LAYERS,
            Modifier.weight(1f),
        ) {
            state.confirmToolSettings()
            state.updatePanel(PanelTab.LAYERS)
        }
        ActionItem(
            Ic.Effects,
            tr("Effects", "افکت‌ها"),
            state.panel == PanelTab.EFFECTS,
            Modifier.weight(1f),
        ) {
            state.confirmToolSettings()
            state.updatePanel(PanelTab.EFFECTS)
        }
    }
}

@Composable
private fun ActionItem(
    icon: Ic,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) StudioColors.AccentSoft else StudioColors.Panel)
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, if (selected) StudioColors.Accent else StudioColors.TextPrimary, 19.dp)
        Text(
            label,
            color = if (selected) StudioColors.Accent else StudioColors.TextMuted,
            fontSize = 9.sp,
            maxLines = 1,
        )
    }
}
