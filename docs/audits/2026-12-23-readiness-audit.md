# Readiness audit before the S25 Ultra install (1.0.18)

Scope: calculations, every screen with realistic worst-case data, interrupted animations and taps, and controls that
gave no feedback. Fixes start from `a7db1f4` on `fix/readiness-audit`.

## Defects fixed

| Area | What happened | Fix |
| --- | --- | --- |
| Reordering Pockets | **Subir**, **Bajar** saved a new order, but no list used it | `RoomPocketLedger` orders each period's Pockets by the saved order |
| Reordering Pockets | A move could swap with a hidden archived Pocket and appear to do nothing | Moves step over archived Pockets; the dialog shows "Posición X de N" and disables the control at each end |
| Cubrir con otro Pocket | "Sin asignar" offered rollover released by an archived Pocket, which the ledger then refused | The offer is capped at new funds minus budgets |
| Daily reminder | Each late run delayed every later one | `ReminderWorker` returns the next run to the chosen time, and waits until that is stored |
| Daily reminder, rate alert | After a clock correction, a run minutes early would be repeated the same day | A run up to five minutes early counts as that day's |
| Alerts | Movement and pace alerts used the opaque launcher icon, which Android draws as a blob | `ic_stat_pocket` |
| Deleting Movements | A second deletion took away the first one's Undo, and changing tab withdrew it | `MovementDeletion` offers one Undo for the series, in the app's scope; Análisis and Comparar show it too |
| Deleting Movements | A double tap on **Eliminar** also reported "Movimiento inexistente" | The second tap joins the deletion under way, or is ignored once it finished |
| Refused changes | Restoring a Pocket or template, archiving a method, changing currency and others failed silently | `executeReporting` shows the reason |
| Refused swipe delete | The card stayed off screen | It slides back |
| Double taps | Two quick taps could open two forms, or close two screens | Navigation acts only from the route a control belongs to |
| Editing a deleted Movement | An empty new-expense form opened | A dialog says the Movement no longer exists |
| Editing a Movement in an archived Pocket | No Pocket looked selected | The archived Pocket is listed and selected |
| Filters in Movimientos | Saved by position, so a new period or currency changed the choice | Saved by id |
| Análisis, weekdays | A weekday without Movements opened a list claiming they were deleted | It is no longer tappable |
| Análisis, calendar | A day whose refund cancelled its expense could not be opened | Any day with Movements opens |
| Movement detail | Long notes did not scroll, and the search keyboard covered the buttons | It scrolls, and opening it closes the keyboard |
| Comparar periodos | Six-digit amounts touched: "SAR 128,450.00SAR 128,450.00" | A 12 dp gap; labels move above when amounts don't fit |
| Movimientos, Pockets, Inicio | Converted amounts squeezed names; badges and amounts wrapped mid-number at large font sizes | Amounts stay whole, badges take one line, and content stacks above a 1.3 font scale |
| Tab bar at 2.0 font scale | "Movimientos" was cut to "Movimient" | The minimum label size no longer grows with the font scale |
| Small text | "Sin presupuesto" was invisible against its card; "SAR45.5" had no gap | Outline; spacing |

## Calculations

Recomputed outside the app from the test data and matched: Pocket availability and rollover, period availability,
average per day, safe daily spending, projection, percent of period elapsed, and the change against the previous period.
Averages drop fractions of a cent (45.50 over 29 days shows 1.56).

## Verification

- `:app:testDebugUnitTest`: 506 tests, none failed. `:app:lintDebug`, `:app:assembleDebugAndroidTest` and `:app:assembleRelease` passed.
- `:app:pixel6Api35DebugAndroidTest`: all 30 tests passed on the reviewed code, including the 2 large visual tours.
- An API 37 emulator at 1080 x 2340 and 450 dpi, the S25 Ultra's default size: 12 periods, 8 Pockets, and 749 or 4,829
  synthetic Movements, with long, Arabic, emoji and one-letter names, at font scales 1.0, 1.3 and 2.0; first-run setup and empty states.
- Interrupted there: rapid tab changes, five quick toggles of the details, a double tap on **Registrar gasto**, and swipes in quick succession.

## Not verified

- A physical phone, Samsung's own font and battery settings, or the signed release build.
- The reminder's return to its time: a host test covers it, but Android would not run the job early on the emulator.
- The alert icons and bank-notification capture on a device in this audit.
- Scrolling speed: a debug build on a software-rendered emulator says nothing useful about the phone.

## Independent review

Gemini 4 Neon reviewed the change because no Codex Sol model was listed. It confirmed five defects: the reminder's early
run and unawaited update, a reminder test that passed without the fix, Undo hidden in Análisis and Comparar, the double
tap on **Eliminar**, and days whose net is zero. All are fixed.
Their tests fail when the fixes are removed, except that no test covers the wait for the reminder update to be stored. A
second Gemini review of these fixes found no code defect.

Accepted limits, neither of which loses stored data:

- Rotating the phone, or anything else that recreates the activity, withdraws an open **Deshacer**. This was already so.
- **Deshacer** tapped in the instant another deletion finishes is ignored once; the renewed offer covers both. Messages
  already queued shorten the time it is shown.
