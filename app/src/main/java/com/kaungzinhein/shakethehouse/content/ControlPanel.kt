package com.kaungzinhein.shakethehouse.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaungzinhein.shakethehouse.R
import com.kaungzinhein.shakethehouse.model.Outcome
import com.kaungzinhein.shakethehouse.model.Place
import com.kaungzinhein.shakethehouse.sim.Phase
import com.kaungzinhein.shakethehouse.sim.ShakeController
import com.kaungzinhein.shakethehouse.sim.ViewMode
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material

// Sizes of the panel and its text. Its colours all come from the theme.
private val PANEL_WIDTH = 480.dp
private val PANEL_PADDING = 24.dp
private val PANEL_CORNER = 28.dp
private val TITLE_SIZE = 24.sp
private val HEADING_SIZE = 18.sp
private val TEXT_SIZE = 16.sp

/** The plain panel beside the model: start and stop, the two views, the two fixes and the result. */
@Composable
fun ControlPanel(controller: ShakeController) {
    val panel = controller.panel
    val running = panel.phase != Phase.IDLE || panel.working
    val colours = PicoTheme.colorScheme
    Column(
        modifier = Modifier
            .width(PANEL_WIDTH)
            .clip(RoundedCornerShape(PANEL_CORNER))
            .backgroundMaterial(true, Material.Regular)
            .padding(PANEL_PADDING),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), fontSize = TITLE_SIZE, fontWeight = FontWeight.Bold, color = colours.labelPrimary)
        Text(
            color = colours.labelSecondary,
            text = when {
                panel.testRuns > 0 -> stringResource(R.string.status_test, panel.testRun, panel.testRuns)
                panel.working -> stringResource(R.string.status_working)
                panel.phase == Phase.SETTLING -> stringResource(R.string.status_settling)
                panel.phase == Phase.SHAKING -> stringResource(R.string.status_shaking)
                panel.phase == Phase.RESTING -> stringResource(R.string.status_resting)
                panel.settled -> stringResource(R.string.status_settled)
                else -> stringResource(R.string.status_ready)
            },
            fontSize = TEXT_SIZE,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Stop takes the place of Start for as long as anything is running, in both views.
            if (running) {
                Button(onClick = { controller.stopShake() }) { Text(stringResource(R.string.action_stop), fontSize = TEXT_SIZE) }
            } else {
                Button(onClick = { controller.startShake("button") }) { Text(stringResource(R.string.action_start), fontSize = TEXT_SIZE) }
            }
            Button(enabled = !panel.settled && !panel.working && panel.testRuns == 0, onClick = { controller.skipToResult() }) {
                Text(stringResource(R.string.action_skip), fontSize = TEXT_SIZE)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { controller.resetRoom() }) { Text(stringResource(R.string.action_reset), fontSize = TEXT_SIZE) }
            Button(onClick = { controller.toggleView() }) {
                Text(
                    stringResource(if (panel.viewMode == ViewMode.INSIDE) R.string.action_table else R.string.action_inside),
                    fontSize = TEXT_SIZE,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !running, onClick = { controller.setFixes(panel.fixes.copy(shelfStrapped = !panel.fixes.shelfStrapped)) }) {
                Text(stringResource(if (panel.fixes.shelfStrapped) R.string.fix_strap_off else R.string.fix_strap_on), fontSize = TEXT_SIZE)
            }
            Button(enabled = !running, onClick = { controller.setFixes(panel.fixes.copy(cupboardStrapped = !panel.fixes.cupboardStrapped)) }) {
                Text(
                    stringResource(if (panel.fixes.cupboardStrapped) R.string.fix_cupboard_off else R.string.fix_cupboard_on),
                    fontSize = TEXT_SIZE,
                )
            }
            Button(enabled = !running, onClick = { controller.setFixes(panel.fixes.copy(bedMoved = !panel.fixes.bedMoved)) }) {
                Text(stringResource(if (panel.fixes.bedMoved) R.string.fix_bed_off else R.string.fix_bed_on), fontSize = TEXT_SIZE)
            }
        }
        panel.before?.let { ResultBlock(stringResource(R.string.result_before), it, afterFixes = false) }
        panel.after?.let { ResultBlock(stringResource(R.string.result_after), it, afterFixes = true) }
    }
}

@Composable
private fun ResultBlock(title: String, outcome: Outcome, afterFixes: Boolean) {
    val colours = PicoTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = HEADING_SIZE, fontWeight = FontWeight.Bold, color = colours.labelPrimary)
        Text(
            stringResource(R.string.result_count, outcome.heavyItemsInPlaces, outcome.heavyItemsTotal),
            fontSize = TEXT_SIZE,
            color = colours.labelPrimary,
        )
        Text(stringResource(R.string.result_sleep, namesIn(outcome, Place.SLEEP)), fontSize = TEXT_SIZE, color = colours.labelSecondary)
        Text(stringResource(R.string.result_shelter, namesIn(outcome, Place.SHELTER)), fontSize = TEXT_SIZE, color = colours.labelSecondary)
        Text(
            stringResource(R.string.result_way_out, namesIn(outcome, Place.WAY_OUT)),
            fontSize = TEXT_SIZE,
            color = colours.labelSecondary,
        )
        Text(
            stringResource(if (outcome.wayOutBlocked) R.string.result_way_out_blocked else R.string.result_way_out_clear),
            fontSize = TEXT_SIZE,
            color = colours.labelPrimary,
        )
        // A heavy item on the open floor is in none of the three places, so it gets its own line.
        if (outcome.heavyItemsDownElsewhere.isNotEmpty()) {
            val names = joinNames(outcome.heavyItemsDownElsewhere.map { it.lowercase() })
            Text(
                stringResource(if (afterFixes) R.string.result_still_fell_elsewhere else R.string.result_fell_elsewhere, names),
                fontSize = TEXT_SIZE,
                color = colours.labelPrimary,
            )
        }
    }
}

/** "shelf", "shelf and cupboard", "shelf, cupboard and bed". */
@Composable
private fun joinNames(names: List<String>): String =
    if (names.size <= 1) names.joinToString("") else names.dropLast(1).joinToString(", ") + " " + stringResource(R.string.result_and) + " " + names.last()

@Composable
private fun namesIn(outcome: Outcome, place: Place): String {
    val names = outcome.items.filter { place in it.places }.map { it.label.lowercase() }
    return if (names.isEmpty()) stringResource(R.string.result_nothing) else names.joinToString(", ")
}
