package com.kaungzinhein.shakethehouse.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaungzinhein.shakethehouse.R
import com.kaungzinhein.shakethehouse.model.ResultColumn
import com.kaungzinhein.shakethehouse.sim.Phase
import com.kaungzinhein.shakethehouse.sim.ShakeController
import com.kaungzinhein.shakethehouse.sim.ViewMode
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material

// Sizes of the panel and its text. Its colours all come from the theme.
private val PANEL_WIDTH = 640.dp
private val PANEL_PADDING = 24.dp
private val PANEL_CORNER = 28.dp
private val PANEL_GAP = 10.dp
private val BUTTON_GAP = 12.dp
private val TITLE_SIZE = 24.sp
private val HEADING_SIZE = 16.sp
private val TEXT_SIZE = 16.sp

// The result table: one column of labels and one column each for before and after the fixes.
private val LABEL_COLUMN = 264.dp
private val VALUE_COLUMN = 160.dp
private val ROW_GAP = 4.dp

/** The plain panel beside the model: start, stop and skip, the two views, the three fixes and the result. */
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
        verticalArrangement = Arrangement.spacedBy(PANEL_GAP),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.app_name), fontSize = TITLE_SIZE, fontWeight = FontWeight.Bold, color = colours.labelPrimary)
            Button(onClick = { controller.toggleView() }) {
                Text(
                    stringResource(if (panel.viewMode == ViewMode.INSIDE) R.string.action_table else R.string.action_inside),
                    fontSize = TEXT_SIZE,
                )
            }
        }
        Text(
            color = colours.labelSecondary,
            text = when {
                panel.testRuns > 0 -> stringResource(R.string.status_test, panel.testRun, panel.testRuns)
                panel.working -> stringResource(R.string.status_working)
                panel.noResult && panel.phase == Phase.IDLE -> stringResource(R.string.status_no_result)
                panel.phase == Phase.SETTLING -> stringResource(R.string.status_settling)
                panel.phase == Phase.SHAKING -> stringResource(R.string.status_shaking)
                panel.phase == Phase.RESTING -> stringResource(R.string.status_resting)
                panel.settled -> stringResource(R.string.status_settled)
                else -> stringResource(R.string.status_ready)
            },
            fontSize = TEXT_SIZE,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP)) {
            // Stop takes the place of Start for as long as anything is running, in both views.
            if (running) {
                Button(onClick = { controller.stopShake() }) { Text(stringResource(R.string.action_stop), fontSize = TEXT_SIZE) }
            } else {
                Button(onClick = { controller.startShake("button") }) { Text(stringResource(R.string.action_start), fontSize = TEXT_SIZE) }
            }
            Button(enabled = !panel.settled && !panel.working && panel.testRuns == 0, onClick = { controller.skipToResult() }) {
                Text(stringResource(R.string.action_skip), fontSize = TEXT_SIZE)
            }
            Button(onClick = { controller.resetRoom() }) { Text(stringResource(R.string.action_reset), fontSize = TEXT_SIZE) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP)) {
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
        if (panel.viewMode == ViewMode.INSIDE) {
            // At life size the panel stays short so it does not cover the room. It says what the
            // room on show came to, and the table is back by the model.
            ResultColumn.onShow(panel.fixes, panel.settled, panel.before, panel.after)?.let {
                ResultLine(ResultColumn.of(it), afterFixes = panel.fixes.any && panel.before != null)
            }
        } else if (panel.before != null || panel.after != null) {
            ResultTable(panel.before?.let { ResultColumn.of(it) }, panel.after?.let { ResultColumn.of(it) })
        }
    }
}

/** The result of the room on show, in a line or two. */
@Composable
private fun ResultLine(result: ResultColumn, afterFixes: Boolean) {
    val colours = PicoTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        Text(
            stringResource(
                if (result.wayOutBlocked) R.string.result_line_blocked else R.string.result_line_clear,
                result.heavyItemsInPlaces,
                result.heavyItemsTotal,
            ),
            fontSize = TEXT_SIZE,
            color = colours.labelPrimary,
        )
        if (result.downElsewhere.isNotEmpty()) {
            Text(
                stringResource(
                    if (afterFixes) R.string.result_fell_elsewhere_after else R.string.result_fell_elsewhere,
                    inASentence(result.downElsewhere),
                ),
                fontSize = TEXT_SIZE,
                color = colours.labelPrimary,
            )
        }
    }
}

/** Before and after side by side, one row for each thing counted. */
@Composable
private fun ResultTable(before: ResultColumn?, after: ResultColumn?) {
    val colours = PicoTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        ResultRow("", stringResource(R.string.result_before), stringResource(R.string.result_after), colours.labelPrimary, heading = true)
        // A room that has not been shaken yet says so once, in its first row.
        ResultRow(
            stringResource(R.string.row_sleep),
            before?.let { names(it.whereYouSleep) } ?: stringResource(R.string.result_not_yet),
            after?.let { names(it.whereYouSleep) } ?: stringResource(R.string.result_not_yet),
            colours.labelSecondary,
        )
        ResultRow(
            stringResource(R.string.row_shelter),
            before?.let { names(it.whereYouShelter) } ?: "",
            after?.let { names(it.whereYouShelter) } ?: "",
            colours.labelSecondary,
        )
        ResultRow(
            stringResource(R.string.row_way_out_items),
            before?.let { names(it.inTheWayOut) } ?: "",
            after?.let { names(it.inTheWayOut) } ?: "",
            colours.labelSecondary,
        )
        ResultRow(
            stringResource(R.string.row_count),
            before?.let { stringResource(R.string.result_count, it.heavyItemsInPlaces, it.heavyItemsTotal) } ?: "",
            after?.let { stringResource(R.string.result_count, it.heavyItemsInPlaces, it.heavyItemsTotal) } ?: "",
            colours.labelPrimary,
        )
        ResultRow(
            stringResource(R.string.row_way_out),
            before?.let { stringResource(if (it.wayOutBlocked) R.string.result_blocked else R.string.result_clear) } ?: "",
            after?.let { stringResource(if (it.wayOutBlocked) R.string.result_blocked else R.string.result_clear) } ?: "",
            colours.labelPrimary,
        )
        // A heavy item on the open floor is in none of the three places, so the count leaves it
        // out. It is named here in a line of its own.
        before?.takeIf { it.downElsewhere.isNotEmpty() }?.let {
            Text(
                stringResource(R.string.result_fell_elsewhere_before, inASentence(it.downElsewhere)),
                fontSize = TEXT_SIZE,
                color = colours.labelPrimary,
            )
        }
        after?.takeIf { it.downElsewhere.isNotEmpty() }?.let {
            Text(
                // "Still" only when there is a result from before the fixes to compare with.
                stringResource(
                    if (before != null) R.string.result_fell_elsewhere_after else R.string.result_fell_elsewhere,
                    inASentence(it.downElsewhere),
                ),
                fontSize = TEXT_SIZE,
                color = colours.labelPrimary,
            )
        }
    }
}

@Composable
private fun ResultRow(label: String, before: String, after: String, colour: Color, heading: Boolean = false) {
    val weight = if (heading) FontWeight.Bold else FontWeight.Normal
    val size = if (heading) HEADING_SIZE else TEXT_SIZE
    Row {
        Text(label, modifier = Modifier.width(LABEL_COLUMN), fontSize = size, fontWeight = weight, color = colour)
        Text(before, modifier = Modifier.width(VALUE_COLUMN), fontSize = size, fontWeight = weight, color = colour)
        Text(after, modifier = Modifier.width(VALUE_COLUMN), fontSize = size, fontWeight = weight, color = colour)
    }
}

@Composable
private fun inASentence(names: List<String>): String = ResultColumn.inASentence(names, stringResource(R.string.result_and))

/** The names in a table cell, or "nothing". */
@Composable
private fun names(names: List<String>): String =
    if (names.isEmpty()) stringResource(R.string.result_nothing) else names.joinToString(", ")
