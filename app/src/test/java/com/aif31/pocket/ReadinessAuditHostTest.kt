package com.aif31.pocket

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aif31.pocket.data.*
import com.aif31.pocket.ui.MoneyText
import com.aif31.pocket.ui.unbroken
import com.aif31.pocket.domain.SupportedCurrency
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regressions from the 2026-12-23 readiness audit: interrupted taps, refused changes, and realistic long data. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w384dp-h832dp") // The S25 Ultra's default size.
@OptIn(ExperimentalTestApi::class)
class ReadinessAuditHostTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val zone = ZoneId.of("Asia/Riyadh")
    private val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
    private val database = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
    private val ledger = RoomPocketLedger(database, clock, zone).also {
        runBlocking { it.execute(LedgerCommand.Initialize(10_000_000)) }
    }

    @After fun tearDown() {
        // The screen goes first: it may still be reading a change the test has already seen.
        compose.activityRule.scenario.close()
        database.close()
    }

    private fun state() = runBlocking { ledger.state.first { !it.needsOnboarding } }
    private fun pocketId(name: String) = state().pockets.first { it.pocket.name == name }.pocket.id
    private fun execute(command: LedgerCommand) = runBlocking { assertEquals(LedgerResult.Success, ledger.execute(command)) }
    private fun expense(id: String, merchant: String, pocket: String = "Supermercado", amount: Long = 1_000, currency: String = "SAR", note: String? = null) = execute(
        LedgerCommand.AddMovement(
            id = id, pocketId = pocketId(pocket), type = MovementType.EXPENSE, accountingAmountMinor = amount,
            occurredAtUtcMillis = clock.millis(), localDate = LocalDate.of(2026, 2, 26), merchant = merchant, note = note,
            originalAmountMinor = if (currency == "SAR") null else 500, originalCurrencyCode = currency,
        ),
    )

    private fun open(tab: String? = null, ledger: PocketLedger = this.ledger) {
        compose.setContent { PocketApp(ledger, undoWindowMillis = 60_000) }
        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        tab?.let { compose.onNodeWithText(it).performClick() }
    }

    /** Runs the node's click action twice before Compose can redraw, as two quick taps on a busy frame would. */
    private fun SemanticsNodeInteraction.doubleTap() {
        val click = fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { click(); click() }
        compose.waitForIdle()
    }

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test fun a_double_tap_opens_one_form_and_a_double_tap_on_back_closes_only_it() {
        open()
        compose.onNodeWithTag("contextual_add").doubleTap()
        compose.onNodeWithTag("movement_form").assertExists()
        compose.onNodeWithContentDescription("Cerrar").doubleTap()
        // One form was opened, so closing it shows Inicio; closing twice must not empty the back stack.
        compose.onNodeWithTag("dashboard_list").assertExists()
        compose.onNodeWithTag("movement_form").assertDoesNotExist()
    }

    @Test fun quick_deletions_share_one_undo_that_survives_a_tab_switch() {
        expense("a", "Primero"); expense("b", "Segundo"); expense("c", "Tercero")
        open("Movimientos")
        for (merchant in listOf("Primero", "Segundo", "Tercero")) {
            compose.onNodeWithText(merchant).performClick()
            compose.onNodeWithText("Eliminar").performClick()
            compose.waitUntilDoesNotExist(hasText(merchant), 5_000)
        }
        compose.waitUntilExactlyOneExists(hasText("3 movimientos eliminados"), 5_000)
        compose.onNodeWithText("Inicio").performClick()
        compose.onNodeWithText("Deshacer").performClick()
        compose.waitUntil(5_000) { state().movements.size == 3 }
        assertEquals(setOf("a", "b", "c"), state().movements.map { it.id }.toSet())
    }

    @Test fun a_refused_deletion_says_why_and_slides_the_card_back() {
        expense("kept", "Conservado")
        val refusing = object : PocketLedger by ledger {
            override suspend fun execute(command: LedgerCommand) =
                if (command is LedgerCommand.DeleteMovement) LedgerResult.Rejected("No se pudo guardar el cambio") else ledger.execute(command)
        }
        open("Movimientos", refusing)
        val left = compose.onNodeWithText("Conservado").getBoundsInRoot().left
        compose.onNodeWithText("Conservado").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 2f * width) }
        compose.waitUntilExactlyOneExists(hasText("No se pudo guardar el cambio"), 5_000)
        compose.waitForIdle()
        assertEquals(left, compose.onNodeWithText("Conservado").getBoundsInRoot().left)
    }

    @Test fun a_filter_keeps_its_currency_when_a_newer_movement_adds_another() {
        expense("sar", "Mercado")
        open("Movimientos")
        compose.onNodeWithTag("filter_currency").performClick()
        compose.onNodeWithTag("filter_currency_option_1").performClick()
        compose.onNodeWithTag("filter_currency").assertTextContains("SAR")
        // Sorted ahead of the SAR expense, so USD takes the position SAR had.
        execute(
            LedgerCommand.AddMovement(
                id = "usd", pocketId = pocketId("Viajes"), type = MovementType.EXPENSE, accountingAmountMinor = 2_000,
                occurredAtUtcMillis = clock.millis() + 60_000, localDate = LocalDate.of(2026, 2, 26), merchant = "Hotel",
                originalAmountMinor = 500, originalCurrencyCode = "USD",
            ),
        )
        compose.waitForIdle()
        compose.onNodeWithTag("filter_currency").assertTextContains("SAR")
        compose.onNodeWithText("Mercado").assertExists()
        compose.onNodeWithText("Hotel").assertDoesNotExist()
    }

    @Test fun editing_a_movement_deleted_meanwhile_says_so_instead_of_opening_an_empty_form() {
        expense("gone", "Desaparece")
        open("Movimientos")
        compose.onNodeWithText("Desaparece").performClick()
        compose.onNodeWithText("Editar").performClick()
        compose.onNodeWithTag("movement_form").assertExists()
        runBlocking { ledger.execute(LedgerCommand.DeleteMovement("gone")) }
        compose.waitUntilExactlyOneExists(hasText("Movimiento no disponible"), 5_000)
        compose.onNodeWithText("Cerrar").performClick()
        compose.onNodeWithTag("history_search").assertExists()
    }

    @Test fun an_edited_movement_still_shows_its_archived_pocket_as_selected() {
        expense("old", "Vuelo", pocket = "Viajes")
        execute(LedgerCommand.ArchivePocket(pocketId("Viajes")))
        open("Movimientos")
        compose.onNodeWithText("Vuelo").performClick()
        compose.onNodeWithText("Editar").performClick()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasTestTag("movement_pocket_Viajes"))
        compose.onNodeWithTag("movement_pocket_Viajes").assertIsSelected()
    }

    @Test fun a_long_note_scrolls_in_the_movement_detail() {
        expense("long", "Nota larga", note = "Compra compartida: la mitad se devuelve la próxima semana. ".repeat(60) + "FIN")
        open("Movimientos")
        compose.onNodeWithText("Nota larga").performClick()
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("FIN", substring = true)) and hasAnyAncestor(isDialog())).assertExists()
        compose.onNodeWithText("Editar").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun moving_a_pocket_steps_over_archived_ones_and_shows_its_position() {
        val pockets = state().pockets.map { it.pocket }
        execute(LedgerCommand.ArchivePocket(pockets[1].id))
        open("Pockets")
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_${pockets[2].name}"))
        compose.onNodeWithTag("pocket_${pockets[2].name}").performClick()
        compose.onNodeWithTag("pocket_position").assertTextEquals("Posición 2 de ${pockets.size - 1}")
        compose.onNodeWithContentDescription("Mover ${pockets[2].name} arriba").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasText("Posición 1 de ${pockets.size - 1}"), 5_000)
        compose.onNodeWithContentDescription("Mover ${pockets[2].name} arriba").assertIsNotEnabled()
    }

    @Test fun restoring_a_template_whose_pocket_is_archived_says_why_it_cannot() {
        execute(LedgerCommand.UpsertTemplate(null, "Hotel mensual", 5_000, pocketId("Viajes"), null))
        execute(LedgerCommand.ArchiveTemplate(state().templates.single().id, true))
        execute(LedgerCommand.ArchivePocket(pocketId("Viajes")))
        open("Ajustes")
        compose.onNodeWithTag("settings_hub").performScrollToNode(hasText("Plantillas recurrentes"))
        compose.onNodeWithText("Plantillas recurrentes").performClick()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Restaurar"))
        compose.onNodeWithText("Restaurar").performClick()
        compose.waitUntilExactlyOneExists(hasText("El Pocket está archivado"), 5_000)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Real text measurement; legacy mode fakes glyph widths.
    fun large_amounts_and_status_badges_stay_on_one_line_in_pockets() {
        execute(LedgerCommand.SetAllocation(state().currentPeriod!!.id, pocketId("Supermercado"), 4_800_000))
        execute(LedgerCommand.SetAllocation(state().currentPeriod!!.id, pocketId("Viajes"), 5_000_000))
        open("Pockets")
        val total = MoneyText.unbroken(9_800_000, SupportedCurrency.SAR)
        compose.onAllNodesWithText(total, useUnmergedTree = true).assertCountEquals(2)
        for (index in 0..1) {
            assertEquals(1, layoutOf(compose.onAllNodesWithText(total, useUnmergedTree = true)[index]).lineCount)
        }
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Supermercado"))
        val badge = layoutOf(
            compose.onNode(hasText("En buen ritmo") and hasAnyAncestor(hasTestTag("pocket_Supermercado")), useUnmergedTree = true),
        )
        assertEquals(1, badge.lineCount)
        assertEquals(false, badge.isLineEllipsized(0))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun a_converted_expense_leaves_its_merchant_room_to_read() {
        execute(
            LedgerCommand.AddMovement(
                id = "mxn", pocketId = pocketId("Supermercado"), type = MovementType.EXPENSE, accountingAmountMinor = 1_875_900,
                occurredAtUtcMillis = clock.millis(), localDate = LocalDate.of(2026, 2, 26), merchant = "Supermercados Internacionales",
                originalAmountMinor = 9_384_500, originalCurrencyCode = "MXN",
            ),
        )
        open("Movimientos")
        val layout = layoutOf(compose.onNodeWithText("Supermercados Internacionales", useUnmergedTree = true))
        // Breaking only at the space means no word was split to fit a narrow column.
        assertEquals(2, layout.lineCount)
        assertEquals("Supermercados ".length, layout.getLineEnd(0))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun the_largest_font_size_splits_no_tab_label_or_pocket_budget() {
        execute(LedgerCommand.SetAllocation(state().currentPeriod!!.id, pocketId("Supermercado"), 4_800_000))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) { PocketApp(ledger) }
        }
        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        for (label in listOf("Inicio", "Movimientos", "Pockets", "Ajustes")) {
            val layout = layoutOf(compose.onNode(hasText(label) and hasAnyAncestor(hasClickAction()), useUnmergedTree = true))
            assertEquals("$label is cut off", false, layout.hasVisualOverflow)
        }
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasTestTag("pocket_row_Supermercado"))
        val budget = layoutOf(compose.onNode(
            hasText("0% consumido", substring = true) and hasAnyAncestor(hasTestTag("pocket_row_Supermercado")),
            useUnmergedTree = true,
        ))
        val text = budget.layoutInput.text.text
        val lines = (0 until budget.lineCount).map { text.substring(budget.getLineStart(it), budget.getLineEnd(it)).trim() }
        assertEquals(true, lines.any { it.endsWith("SAR\u00A048,000.00") })
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun six_digit_amounts_keep_a_gap_between_the_compared_periods() {
        execute(LedgerCommand.UpdatePeriodFunds(state().currentPeriod!!.id, 88_845_000))
        execute(LedgerCommand.CreateNextPeriod())
        val (previous, next) = state().periods.sortedBy { it.start }.takeLast(2)
        execute(LedgerCommand.UpdatePeriodFunds(next.id, 88_845_000))
        compose.setContent { ComparisonScreen(state(), next.id, previous.id, { _, _ -> }, {}) }
        compose.onNodeWithTag("comparison_list").performScrollToNode(hasContentDescription("Fondos nuevos. ", substring = true))
        fun value(column: String) = compose.onNodeWithTag("comparison_value_${column}_Fondos nuevos", useUnmergedTree = true)
        for (column in listOf("current", "baseline")) assertEquals(1, layoutOf(value(column)).lineCount)
        val gap = value("baseline").getUnclippedBoundsInRoot().left - value("current").getUnclippedBoundsInRoot().right
        assertEquals(12f, gap.value, 1f)
    }

    @Test fun a_double_tap_on_delete_reports_no_missing_movement() = doubleTapDelete(ledger)

    @Test fun a_second_tap_after_the_deletion_finished_reports_no_missing_movement() = doubleTapDelete(
        object : PocketLedger by ledger {
            // Finishes before the second tap arrives, as a fast deletion on a busy frame would.
            override suspend fun execute(command: LedgerCommand) =
                if (command is LedgerCommand.DeleteMovement) runBlocking { ledger.execute(command) } else ledger.execute(command)
        },
    )

    private fun doubleTapDelete(ledger: PocketLedger) {
        expense("once", "Repetido")
        open("Movimientos", ledger)
        compose.onNodeWithText("Repetido").performClick()
        compose.onNodeWithText("Eliminar").doubleTap()
        compose.waitUntilExactlyOneExists(hasText("Deshacer"), 5_000)
        // A refusal of the second tap would wait behind this message and show once it closes.
        compose.onNodeWithText("Deshacer").performClick()
        compose.waitUntilExactlyOneExists(hasText("Repetido"), 5_000)
        compose.waitForIdle()
        compose.onNodeWithText("Movimiento inexistente").assertDoesNotExist()
    }

    @Test fun undo_stays_available_after_going_back_to_the_analysis() {
        expense("drilled", "Panadería")
        open()
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Análisis del periodo"))
        compose.onNodeWithText("Análisis del periodo").performClick()
        compose.onNodeWithTag("analysis_list").performScrollToNode(hasText("Panadería"))
        compose.onNodeWithText("Panadería").performClick()
        compose.onNode(hasText("Panadería") and hasAnyAncestor(hasTestTag("movements_list"))).performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Deshacer"), 5_000)
        compose.onNodeWithContentDescription("Atrás").performClick()
        compose.onNodeWithTag("analysis_list").assertExists()
        compose.onNodeWithText("Deshacer").performClick()
        compose.waitUntil(5_000) { state().movements.size == 1 }
    }

    @Test fun undo_stays_available_in_the_period_comparison() {
        expense("compared", "Panadería")
        execute(LedgerCommand.CreateNextPeriod())
        open("Movimientos")
        compose.onNodeWithText("Panadería").performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Deshacer"), 5_000)
        compose.onNodeWithText("Inicio").performClick()
        compose.onNodeWithContentDescription("Mostrar métricas del periodo").performClick()
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Comparar periodos"))
        // Semantic click: the button can sit under the add button or the message.
        compose.onNodeWithText("Comparar periodos").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntilExactlyOneExists(hasTestTag("comparison_list"), 5_000)
        compose.onNodeWithText("Deshacer").performClick()
        compose.waitUntil(5_000) { state().movements.size == 1 }
    }

    @Test fun only_days_with_movements_open_a_list_even_when_a_refund_cancels_the_expense() {
        expense("thursday", "Mercado") // 26 February 2026.
        execute(
            LedgerCommand.AddMovement(
                id = "refund", pocketId = pocketId("Supermercado"), type = MovementType.REFUND, accountingAmountMinor = 1_000,
                occurredAtUtcMillis = clock.millis(), localDate = LocalDate.of(2026, 2, 26), merchant = "Mercado",
            ),
        )
        compose.setContent { AnalysisScreen(state(), state().currentPeriod!!.id, onPeriodChange = {}, onBack = {}) }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Promedio por día de la semana"))
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("jue"))
        compose.onNodeWithText("jue").assertHasClickAction()
        compose.onNodeWithText("mié").assertHasNoClickAction()
        compose.onNodeWithContentDescription("26: SAR", substring = true).assertHasClickAction()
        compose.onNodeWithContentDescription("25: SAR", substring = true).assertDoesNotExist()
    }
}
