package vn.edu.se405.edgeaisquat.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.session.RepReport
import vn.edu.se405.edgeaisquat.history.CriterionRecord
import vn.edu.se405.edgeaisquat.ui.session.phaseText

private val Pill = RoundedCornerShape(50)
private val Card = RoundedCornerShape(22.dp)

/** Dark translucent panel that keeps text readable over the camera image. */
@Composable
fun Glass(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = Card, content: @Composable () -> Unit) {
    Box(modifier.clip(shape).background(SquatPalette.Glass).border(1.dp, Color.White.copy(alpha = 0.08f), shape)) {
        content()
    }
}

@Composable
fun StatusPill(badge: StatusBadge) {
    val color = SquatPalette.of(badge.tone)
    Glass(shape = Pill) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(badge.label, color = SquatPalette.Text, style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun InfoPill(text: String, onClick: (() -> Unit)? = null, accent: Color = SquatPalette.Muted) {
    val click = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Glass(modifier = Modifier.clip(Pill).then(click), shape = Pill) {
        Text(text, color = accent, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
    }
}

/** Counter with the current phase and interrupted (not counted) reps underneath. */
@Composable
fun RepCounter(count: Int, phase: MotionPhase?, interrupted: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$count", style = CounterStyle, color = SquatPalette.Text)
            Spacer(Modifier.width(6.dp))
            Text("lượt", style = MaterialTheme.typography.titleMedium, color = SquatPalette.Muted,
                modifier = Modifier.padding(bottom = 8.dp))
        }
        Text("Pha: ${phaseText(phase)}", color = SquatPalette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (interrupted > 0) {
            Text("Dở: $interrupted (không tính)", color = SquatPalette.Amber, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun ChipView(chip: CriterionChip) {
    val color = SquatPalette.of(chip.tone)
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(chip.name, color = SquatPalette.Muted, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        Text(chip.value, color = color, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

/** Last completed repetition: measured depth/tempo, then C1 (depth) and C2 (tempo) chips. */
@Composable
fun LastRepCard(rep: RepReport?, hasTemplate: Boolean, modifier: Modifier = Modifier) {
    Glass(modifier) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val m = rep?.measurement
            val line = if (rep == null || m == null) "Chưa có lượt hoàn tất" else
                "#${rep.ordinal} · gối ${m.minKneeDeg.toInt()}° · xuống ${HudText.seconds(m.descentMs)} · lên ${HudText.seconds(m.ascentMs)}"
            Text(line, color = if (m == null) SquatPalette.Muted else SquatPalette.Text,
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ChipView(HudText.criterion("Độ sâu", CriterionRecord.of(rep?.depth), hasTemplate))
            ChipView(HudText.criterion("Nhịp", CriterionRecord.of(rep?.tempo), hasTemplate))
        }
    }
}

/**
 * The camera gets its own area and the HUD sits around it, never on top of it, so the user
 * can always check that the whole body is in frame. Portrait: header above, footer below;
 * landscape: one side panel on the right.
 */
@Composable
fun WorkoutLayout(
    camera: @Composable BoxScope.() -> Unit,
    header: @Composable ColumnScope.() -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds(), content = camera)
                Column(Modifier.width(SIDE_PANEL_WIDTH).fillMaxHeight().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    header()
                    Spacer(Modifier.weight(1f))
                    footer()
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = header)
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), content = camera)
                Column(Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), content = footer)
            }
        }
    }
}

private val SIDE_PANEL_WIDTH = 360.dp

enum class HudButtonKind { PRIMARY, DANGER, SECONDARY }

@Composable
fun RowScope.HudButton(text: String, kind: HudButtonKind, onClick: () -> Unit, weight: Float = 1f) {
    val (bg, fg, edge) = when (kind) {
        HudButtonKind.PRIMARY -> Triple(SquatPalette.Mint, SquatPalette.Ink, SquatPalette.Mint)
        HudButtonKind.DANGER -> Triple(SquatPalette.Coral.copy(alpha = 0.18f), SquatPalette.Coral, SquatPalette.Coral)
        HudButtonKind.SECONDARY -> Triple(SquatPalette.Glass, SquatPalette.Text, Color.White.copy(alpha = 0.16f))
    }
    Box(
        Modifier.weight(weight).heightIn(min = 56.dp).clip(Pill).background(bg).border(1.dp, edge, Pill)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 1)
    }
}

/** Full-width message above the controls (template on the other leg, errors). */
@Composable
fun Banner(text: String, tone: Tone) {
    val color = SquatPalette.of(tone)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(14.dp)).padding(12.dp),
    ) {
        Text(text, color = SquatPalette.Text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Two or more mutually exclusive options; [enabled] false shows the choice but locks it. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, enabled: Boolean, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Pill).background(SquatPalette.PanelHigh).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val isOn = option == selected
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(Pill)
                    .background(if (isOn) SquatPalette.Mint else Color.Transparent)
                    .clickable(enabled = enabled && !isOn) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label(option), style = MaterialTheme.typography.labelLarge,
                    color = when {
                        isOn -> SquatPalette.Ink
                        enabled -> SquatPalette.Text
                        else -> SquatPalette.Muted.copy(alpha = 0.5f)
                    })
            }
        }
    }
}
