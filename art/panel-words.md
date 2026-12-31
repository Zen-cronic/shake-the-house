# Tremblay

## Words to use throughout

| Current term | Use | In the panel | Keep |
|---|---|---|---|
| Stored shake | Same shake | This model replays the same strong shake. | One stored motion for one imaginary bedroom |
| Where you sleep | Bed | On the bed | Sleep area follows the bed's starting position for this run |
| Where you shelter | Desk area | At the desk | Includes the margin around the desk |
| Way out | Doorway | Doorway blocked | The floor area in front of the door |
| Down | Ended up | Heavy items in these areas | A heavy item counts once across all three places, only if it ended in an area it started outside |
| Fixes | Fixes | After fixes | Any selected combination of the three changes |

Keep the system theme, layout, item names, resource keys, format arguments and controls. This is a wording proposal. Each `\n` below is an Android line break inside one button. The first line describes the current room and the second gives the action. Check the longest pair at the existing button height and 16 sp before adoption. Update any text-based recording selectors using the old and new columns.

## Full string list

| Key | Current | Proposed | Why and first reading |
|---|---|---|---|
| `app_name` | Tremblay | Tremblay | A short name to remember. The first line on the panel says what the app does. |
| `status_ready` | Strong shaking for about seven seconds. Furniture may fall. Stop ends it. | This model replays the same strong shake for about seven seconds. Furniture may fall. Press Stop to end it. | I know what moves, for how long and how to stop it. The model repeats one motion. |
| `status_settling` | The room is settling before the shake. | The room is settling before the shake. | The shake has yet to start. |
| `status_shaking` | The room is shaking hard. Standing would be difficult. | The room is shaking hard. Standing would be difficult. | The room moves. I have no instruction to stand up. |
| `status_resting` | The shaking has stopped. Furniture is settling. | The shaking has stopped. Furniture is settling. | I wait for the final positions. |
| `status_settled` | The room has come to rest | The room is still. See where the furniture landed. | I can inspect the result now. |
| `status_working` | Calculating where the furniture will end up in this model. | Calculating where the furniture will end up in this model. | Skipping playback still takes time. |
| `status_no_result` | The model couldn’t calculate the result. Start the shake to see what happens. | The model couldn’t calculate the result. Start the shake to see what happens. | I can play the shake. The app supplies no more specific cause. |
| `status_test` | Replaying the same shake, run %1$d of %2$d | Replaying the same shake, run %1$d of %2$d | I can follow the repeat test. |
| `action_start` | Start the shake | Start the shake | I start the motion described above. |
| `action_stop` | Stop | Stop | I can find the exact word from the warning even while the model moves. |
| `action_skip` | Skip to the result | Skip to the result | I can see how it ends without watching the shake. |
| `action_reset` | Reset furniture | Reset furniture | This restores the starting arrangement with my chosen fixes. |
| `action_inside` | Look from under the desk | Look from under the desk | I know where the view will put me. |
| `action_table` | Return to the table | Return to the table | I switch back to the small model. |
| `fix_strap_on` | Strap the shelf | Shelf strap off\nAttach to wall | I can attach the missing strap. |
| `fix_strap_off` | Unstrap the shelf | Shelf strap on\nRemove strap | I can undo the shelf fix. |
| `fix_cupboard_on` | Strap the cupboard | Cupboard strap off\nAttach to wall | The cupboard has its own wall strap. |
| `fix_cupboard_off` | Unstrap the cupboard | Cupboard strap on\nRemove strap | I can remove just this strap. |
| `fix_bed_on` | Move the bed | Bed in centre\nMove to wall | I can move the bed beside the right wall. |
| `fix_bed_off` | Put the bed back | Bed by wall\nMove to centre | I can restore the first bed position. |
| `result_before` | Before the fixes | No fixes | I see the run with all three switches off. |
| `result_after` | After the fixes | With fixes | This can include just one change. |
| `row_sleep` | Where you sleep | On the bed | I look for a heavy item where I sleep. |
| `row_shelter` | Where you shelter | At the desk | I check the shelter area, including its edges. |
| `row_way_out_items` | In the way out | In front of the door | This row names the items there. |
| `row_count` | Heavy items down in these places | Heavy items in these areas | I count distinct heavy items that ended up in a new area. Passing through or tipping elsewhere does not count. |
| `row_way_out` | Way out | Doorway | This row tells me whether the exit is blocked. |
| `result_count` | %1$d of %2$d | %1$d of %2$d | The denominator is all heavy items in the model. |
| `result_blocked` | blocked | blocked | A heavy item ended up in the doorway area. |
| `result_clear` | clear | clear | No heavy item ended up there. |
| `result_nothing` | none | none | No heavy item entered and stayed in this area. |
| `result_not_yet` | not shaken yet | No run yet | The empty cells below have no result yet. |
| `result_and` | and | and | Joins the last two item names in a sentence. |
| `result_line_blocked` | Way out blocked. Heavy items down where you sleep, shelter or leave: %1$d of %2$d | Doorway blocked. %1$d of %2$d heavy items ended up at the bed, desk or door. | I hear the exit result first, then the combined count. |
| `result_line_clear` | Way out clear. Heavy items down where you sleep, shelter or leave: %1$d of %2$d | Doorway clear. %1$d of %2$d heavy items ended up at the bed, desk or door. | The doorway can be clear while furniture rests on the bed. |
| `result_fell_elsewhere` | The %1$s fell onto the open floor | The %1$s fell on the open floor, outside these areas. | A fall can be missing from the count. |
| `result_fell_elsewhere_before` | Before the fixes the %1$s fell onto the open floor | With no fixes, the %1$s fell on the open floor, outside these areas. | I know which run had this other fall. |
| `result_fell_elsewhere_after` | The %1$s still fell onto the open floor | With fixes, the %1$s fell on the open floor, outside these areas. | The earlier run need not have left that item on the open floor. |

## Reading the result

In the first run the cupboard ends up on the bed and the shelf in front of the door. The desk area gets neither. The result is 2 of 3, doorway blocked. With all three changes the result is 0 of 3, doorway clear. A cupboard on the open floor still gets its own sentence even at 0 of 3.

This is a self-review of wording. The panel has not been rendered with the proposals. The results describe this made-up room and this stored shake only. They cannot predict a real earthquake or establish that a home is safe.
