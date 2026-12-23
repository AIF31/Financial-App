package com.aif31.pocket

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aif31.pocket.data.FinanceDatabase
import com.aif31.pocket.data.RoomPocketLedger
import com.aif31.pocket.data.LedgerCommand
import com.aif31.pocket.data.LedgerResult
import com.aif31.pocket.data.PocketLedger
import com.aif31.pocket.data.MovementType
import com.aif31.pocket.data.PocketIconKey
import com.aif31.pocket.domain.SupportedCurrency
import com.aif31.pocket.fx.ExchangeRateRepository
import com.aif31.pocket.fx.FxQuote
import com.aif31.pocket.notifications.NotificationSuggestionStore
import com.aif31.pocket.notifications.ParsedPayment
import com.aif31.pocket.settings.AppPreferences
import com.aif31.pocket.settings.PreferencesStore
import com.aif31.pocket.settings.ReminderScheduler
import com.aif31.pocket.settings.ReminderStatus
import com.aif31.pocket.ui.MoneyText
import com.aif31.pocket.ui.SettingsSection
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
@OptIn(ExperimentalTestApi::class)
class PocketAppHostFlowTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var database: FinanceDatabase

    @Before fun setUp() {
        database = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
    }

    @Test
    fun prefilled_large_funds_and_allocations_save_without_retyping() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(200_000))
            val state = ledger.state.first()
            val pocket = state.pockets.first { it.pocket.name == "Viajes" }.pocket
            ledger.execute(LedgerCommand.SetAllocation(state.currentPeriod!!.id, pocket.id, 100_000))
        }
        compose.setContent { PocketApp(ledger) }
        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Viajes"))
        compose.onNodeWithTag("pocket_Viajes").performClick()
        compose.onNodeWithText("Guardar presupuesto").performClick()
        compose.waitUntilDoesNotExist(hasTestTag("allocation_amount"), 5_000)
        assertEquals(100_000L, runBlocking { ledger.state.first().pockets.single { it.pocket.name == "Viajes" }.budgetMinor })
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText(SettingsSection.PERIOD.title).performClick()
        compose.onNodeWithText("Guardar fondos").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasText("Fondos guardados"), 5_000)
        assertEquals(200_000L, runBlocking { ledger.state.first().newFundsMinor })
    }

    @Test
    fun period_funds_return_the_current_period_to_its_prior_currency() {
        val zone = ZoneId.of("Asia/Riyadh")
        runBlocking {
            val february = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
            february.execute(LedgerCommand.Initialize(375_000))
            val first = february.state.first { !it.needsOnboarding }.currentPeriod!!
            february.execute(LedgerCommand.ScheduleCurrencyChange(
                SupportedCurrency.USD, "0.2666666666666666666666666666666667", first.endExclusive, "SAMA_PARITY",
            ))
        }
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-03-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.CatchUpPeriods(preferredStartDay = 25)) }
        compose.setContent {
            ledger.state.collectAsState(initial = null).value?.let {
                SettingsScreen(
                    state = it, ledger = ledger, preferences = AppPreferences(),
                    preferencesStore = null, reminderScheduler = null,
                    onCreateBackup = {}, onCreateCsv = {}, onPickBackup = {},
                    onRequestNotificationPermission = {}, padding = PaddingValues(),
                    section = SettingsSection.PERIOD, onSectionChange = {},
                )
            }
        }

        compose.waitUntilExactlyOneExists(hasText("Fondos nuevos USD"), 5_000)
        compose.onNodeWithText("SAR").performClick()
        compose.onNodeWithText("Volver a SAR").performClick()

        compose.waitUntilExactlyOneExists(hasText("Fondos nuevos SAR"), 5_000)
        val reverted = runBlocking { ledger.state.first().currentPeriod!! }
        assertEquals(SupportedCurrency.SAR, reverted.accountingCurrency)
        assertEquals(375_000L, reverted.newFundsMinor)
        compose.onNodeWithTag("period_funds").assertTextContains(MoneyText.editable(375_000L))
        compose.onNodeWithText("Este periodo ahora está en SAR").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun period_funds_change_the_current_period_to_a_quoted_third_currency() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        val quotes = object : ExchangeRateRepository {
            override suspend fun quote(requestedDate: LocalDate, base: SupportedCurrency, quote: SupportedCurrency, forceRefresh: Boolean) =
                FxQuote(requestedDate, requestedDate, base, quote, "4.8", "BANXICO")
        }
        compose.setContent {
            ledger.state.collectAsState(initial = null).value?.let {
                SettingsScreen(
                    state = it, ledger = ledger, preferences = AppPreferences(onlineFxEnabled = true),
                    preferencesStore = null, reminderScheduler = null, exchangeRates = quotes,
                    onCreateBackup = {}, onCreateCsv = {}, onPickBackup = {},
                    onRequestNotificationPermission = {}, padding = PaddingValues(),
                    section = SettingsSection.PERIOD, onSectionChange = {},
                )
            }
        }

        compose.waitUntilExactlyOneExists(hasText("Fondos nuevos SAR"), 5_000)
        compose.onNodeWithText("MXN").performClick()
        compose.waitUntilExactlyOneExists(hasText("Cambiar a MXN"), 5_000)
        compose.onNodeWithText("Cambiar a MXN").performClick()

        compose.waitUntilExactlyOneExists(hasText("Fondos nuevos MXN"), 5_000)
        val changed = runBlocking { ledger.state.first().currentPeriod!! }
        assertEquals(480_000L, changed.newFundsMinor)
        compose.onNodeWithTag("period_funds").assertTextContains(MoneyText.editable(480_000L))
    }

    @Test
    fun templates_use_preferred_currency_allow_selection_and_preserve_large_amounts_on_edit() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(200_000, accountingCurrency = SupportedCurrency.USD)) }
        compose.setContent {
            val state = ledger.state.collectAsState(initial = null).value
            state?.let {
                SettingsScreen(
                    state = it, ledger = ledger,
                    preferences = AppPreferences(defaultExpenseCurrency = SupportedCurrency.USD),
                    preferencesStore = null, reminderScheduler = null,
                    onCreateBackup = {}, onCreateCsv = {}, onPickBackup = {},
                    onRequestNotificationPermission = {}, padding = PaddingValues(),
                    section = SettingsSection.TEMPLATES, onSectionChange = {},
                )
            }
        }
        compose.waitUntilExactlyOneExists(hasText("Importe USD"), 5_000)
        compose.onNodeWithText("Nombre de plantilla").performTextInput("Renta")
        compose.onNodeWithText("MXN").performClick()
        compose.onNodeWithText("Importe MXN").performTextInput("1500.00")
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("template_pocket_Supermercado"))
        compose.onNodeWithTag("template_pocket_Supermercado").performClick()
        compose.onNodeWithText("Añadir plantilla").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { ledger.state.first().templates.size == 1 } }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Renta: MXN 1,500.00"))
        compose.onNodeWithText("Renta: MXN 1,500.00").performClick()
        compose.onNodeWithText("Guardar plantilla").performScrollTo().performClick()
        compose.waitUntilExactlyOneExists(hasText("Añadir plantilla"), 5_000)
        val saved = runBlocking { ledger.state.first().templates.single() }
        assertEquals(150_000L, saved.amountMinor)
        assertEquals(SupportedCurrency.MXN, saved.inputCurrency)
    }

    @Test
    fun user_completes_the_core_spending_flow_through_the_public_UI() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        val preferences = FakePreferences()
        compose.setContent { PocketApp(ledger, preferences = preferences) }

        compose.waitUntilExactlyOneExists(hasText("Configura tu primer periodo"), 5_000)
        compose.onNodeWithTag("new_funds").performTextInput("1000.00")
        compose.onNodeWithTag("start_day").performTextReplacement("10")
        compose.onNodeWithText("Comenzar").performScrollTo().performClick()
        compose.waitUntilDoesNotExist(hasText("Configura tu primer periodo"), 10_000)
        compose.waitUntil(5_000) { preferences.current.futurePeriodStartDay == 10 }
        compose.waitUntilAtLeastOneExists(hasText("SAR 1,000.00"), 5_000)

        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Supermercado"))
        compose.onNodeWithTag("pocket_Supermercado").performClick()
        compose.onNodeWithTag("allocation_amount").performTextReplacement("300.00")
        compose.onNodeWithText("Guardar presupuesto").performClick()
        compose.onNodeWithText("Inicio").performClick()
        compose.onNodeWithTag("contextual_add").performClick()
        compose.onNodeWithTag("movement_amount").performTextInput("100.00")
        compose.onNodeWithTag("movement_pocket_Supermercado").performClick()
        compose.onNodeWithText("Guardar gasto", substring = true).performClick()

        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        compose.waitUntil(5_000) {
            runBlocking {
                ledger.state.first().pockets.any {
                    it.pocket.name == "Supermercado" && it.availabilityMinor == 20_000L
                }
            }
        }

        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasText("SAR 200.00 disponibles"))
        compose.onNodeWithText("SAR 200.00 disponibles").assertIsDisplayed()
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasTestTag("pocket_row_Supermercado"))
        compose.onNodeWithTag("rollover_Supermercado", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Movimientos").performClick()
        compose.onNodeWithText("-\u00A0SAR\u00A0100.00").assertIsDisplayed()
    }

    @Test
    fun decimal_entry_accepts_typed_and_pasted_dot_or_comma_and_rejects_repeated_separators() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasTestTag("new_funds"), 5_000)
        compose.onNodeWithTag("new_funds").performTextReplacement("12,50")
        compose.onNodeWithText("Comenzar").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { ledger.state.first().newFundsMinor == 1_250L } }

        compose.waitUntilExactlyOneExists(hasText("Ajustes"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText(SettingsSection.PERIOD.title).performClick()
        compose.onNodeWithTag("period_funds").performTextClearance()
        compose.onNodeWithTag("period_funds").performTextInput("20,25")
        compose.onNodeWithText("Guardar fondos").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { ledger.state.first().newFundsMinor == 2_025L } }

        compose.onNodeWithTag("period_funds").performTextReplacement("30.75")
        compose.onNodeWithText("Guardar fondos").performClick()
        compose.waitUntil(5_000) { runBlocking { ledger.state.first().newFundsMinor == 3_075L } }

        compose.onNodeWithTag("period_funds").performTextReplacement("1.2.3")
        compose.onNodeWithText("Guardar fondos").performClick()
        compose.waitUntilExactlyOneExists(hasText("Escribe fondos válidos"), 5_000)
        assertEquals(3_075L, runBlocking { ledger.state.first().newFundsMinor })

        compose.onNodeWithTag("period_funds").performTextReplacement("-30.75")
        compose.onNodeWithText("Guardar fondos").performClick()
        compose.waitUntilExactlyOneExists(hasText("Los fondos no pueden ser negativos"), 5_000)
        assertEquals(3_075L, runBlocking { ledger.state.first().newFundsMinor })
    }

    @Test
    fun new_expense_uses_default_payment_and_template_method_overrides_it() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val state = ledger.state.first { !it.needsOnboarding }
            val cashId = state.paymentMethods.single { it.name == "Efectivo" }.id
            ledger.execute(
                LedgerCommand.UpsertTemplate(
                    id = "cash-template",
                    name = "Plantilla efectivo",
                    amountMinor = 2_500,
                    pocketId = state.pockets.first().pocket.id,
                    paymentMethodId = cashId,
                    inputCurrency = com.aif31.pocket.domain.SupportedCurrency.USD,
                )
            )
        }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        compose.onNodeWithTag("contextual_add").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("movement_form"), 5_000)
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Tarjeta"))
        compose.onNodeWithText("Tarjeta").assertIsDisplayed().assertIsSelected()

        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Plantilla efectivo"))
        compose.onNodeWithText("Plantilla efectivo").performClick()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Efectivo"))
        compose.onNodeWithText("Efectivo").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("Tarjeta").assertIsNotSelected()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasTestTag("movement_currency_USD"))
        compose.onNodeWithTag("movement_currency_USD").assertIsSelected()
        compose.onNodeWithTag("movement_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("25.00"))
        )
    }

    @Test
    fun settings_selects_an_active_default_payment_or_none() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        compose.setContent {
            val state = ledger.state.collectAsState(initial = null).value
            state?.let {
                SettingsScreen(
                    state = it,
                    ledger = ledger,
                    preferences = AppPreferences(),
                    preferencesStore = null,
                    reminderScheduler = null,
                    onCreateBackup = {},
                    onCreateCsv = {},
                    onPickBackup = {},
                    onRequestNotificationPermission = {},
                    padding = PaddingValues(),
                    section = SettingsSection.PAYMENT_METHODS,
                    onSectionChange = {},
                )
            }
        }

        compose.waitUntilExactlyOneExists(hasTestTag("settings_list"), 5_000)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("default_payment_Tarjeta"))
        compose.onNodeWithTag("default_payment_Tarjeta").assertIsSelected()

        compose.onNodeWithTag("default_payment_none").performClick()
        // Room can commit before this screen's collector renders the new selection.
        compose.waitUntilExactlyOneExists(
            hasTestTag("default_payment_none") and isSelected(), 5_000,
        )
        compose.onNodeWithTag("default_payment_none").assertIsSelected()
        compose.onNodeWithTag("default_payment_Tarjeta").assertIsNotSelected()
        assertEquals(null, runBlocking { ledger.state.first().defaultPaymentMethodId })

        compose.onNodeWithTag("default_payment_Efectivo").performClick()
        val cashId = runBlocking { ledger.state.first().paymentMethods.single { it.name == "Efectivo" }.id }
        compose.waitUntilExactlyOneExists(
            hasTestTag("default_payment_Efectivo") and isSelected(), 5_000,
        )
        compose.onNodeWithTag("default_payment_Efectivo").assertIsSelected()
        assertEquals(cashId, runBlocking { ledger.state.first().defaultPaymentMethodId })
    }

    @Test
    fun dashboard_expense_action_opens_a_full_screen_task_and_returns_to_inicio() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }

        compose.setContent { PocketApp(ledger) }
        compose.waitUntilExactlyOneExists(hasTestTag("contextual_add"), 5_000)
        compose.onNodeWithTag("contextual_add").assertIsDisplayed()
        compose.onNodeWithTag("contextual_add").performClick()

        compose.waitUntilExactlyOneExists(hasText("Nuevo gasto"), 5_000)
        compose.onAllNodesWithText("Inicio").assertCountEquals(0)
        compose.onNodeWithTag("movement_amount").performTextInput("12.34")
        compose.onNodeWithTag("movement_pocket_Supermercado").performClick()
        compose.onNodeWithText("Guardar gasto", substring = true).performClick()

        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        compose.onNodeWithText("Inicio").assertExists()
        val saved = runBlocking {
            ledger.state.first { it.movements.size == 1 }.movements.single()
        }
        assertEquals(1_234L, saved.accountingAmountMinor)
    }

    @Test
    fun quick_expense_keeps_advanced_fields_behind_more_details() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }

        compose.setContent { PocketApp(ledger) }
        compose.waitUntilExactlyOneExists(hasTestTag("contextual_add"), 5_000)
        compose.onNodeWithTag("contextual_add").performClick()

        compose.onNodeWithText("Fecha y hora").assertDoesNotExist()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Más detalles"))
        compose.onNodeWithText("Más detalles").performClick()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Fecha y hora"))
        compose.onNodeWithText("Fecha y hora").assertIsDisplayed()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Ocultar detalles"))
        compose.onNodeWithText("Ocultar detalles").assertIsDisplayed()
    }

    @Test
    fun movement_draft_survives_saved_state_restoration() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PocketApp(ledger) }
        compose.waitUntilExactlyOneExists(hasTestTag("contextual_add"), 5_000)
        compose.onNodeWithTag("contextual_add").performClick()
        compose.onNodeWithTag("movement_amount").performTextInput("12.34")
        compose.onNodeWithTag("movement_pocket_Supermercado").performClick()

        restoration.emulateSavedInstanceStateRestore()

        compose.waitUntilExactlyOneExists(hasTestTag("movement_amount"), 5_000)
        compose.onNodeWithTag("movement_amount").assertTextContains("12.34")
        compose.onNodeWithTag("movement_pocket_Supermercado").assertIsDisplayed()
    }

    @Test
    fun daily_reminder_can_be_enabled_and_disabled_through_settings() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(com.aif31.pocket.data.LedgerCommand.Initialize(100_000)) }
        val preferences = FakePreferences()
        val scheduler = FakeReminderScheduler()
        compose.setContent { PocketApp(ledger, preferences = preferences, reminderScheduler = scheduler) }

        compose.waitUntilExactlyOneExists(hasText("Inicio"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("Recordatorio diario").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onAllNodesWithText("Inicio").assertCountEquals(0)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("reminder_switch"))
        compose.onNodeWithTag("reminder_time").performTextReplacement("08:30")
        compose.onNodeWithTag("reminder_switch").performClick()
        compose.waitUntil(5_000) {
            preferences.current.reminderEnabled && scheduler.enabled == true && scheduler.time == LocalTime.of(8, 30)
        }
        compose.onNodeWithTag("reminder_switch").performClick()
        compose.waitUntil(5_000) { !preferences.current.reminderEnabled && scheduler.enabled == false }
    }

    @Test
    fun history_search_and_each_filter_are_observable() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val ledger = RoomPocketLedger(database, clock, zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val state = ledger.state.first { !it.needsOnboarding }
            val supermarket = state.pockets.first { it.pocket.name == "Supermercado" }
            val travel = state.pockets.first { it.pocket.name == "Viajes" }
            val cash = state.paymentMethods.first { it.name == "Efectivo" }
            val card = state.paymentMethods.first { it.name == "Tarjeta" }
            ledger.execute(LedgerCommand.AddMovement(id = "market", pocketId = supermarket.pocket.id, type = MovementType.EXPENSE,
                accountingAmountMinor = 1_000, occurredAtUtcMillis = clock.millis(), localDate = java.time.LocalDate.of(2026, 2, 26),
                merchant = "Mercado", note = "fruta fresca", paymentMethodId = cash.id))
            ledger.execute(LedgerCommand.AddMovement(id = "hotel", pocketId = travel.pocket.id, type = MovementType.EXPENSE,
                accountingAmountMinor = 2_000, occurredAtUtcMillis = clock.millis() + 1, localDate = java.time.LocalDate.of(2026, 2, 26),
                merchant = "Hotel", paymentMethodId = card.id, originalAmountMinor = 500, originalCurrencyCode = "USD"))
            ledger.execute(LedgerCommand.CreateNextPeriod())
            val nextPeriod = ledger.state.first { it.periods.size == 2 }.periods.last()
            ledger.execute(LedgerCommand.AddMovement(id = "taxi", pocketId = travel.pocket.id, type = MovementType.EXPENSE,
                accountingAmountMinor = 3_000, occurredAtUtcMillis = clock.millis() + 2, localDate = nextPeriod.start,
                merchant = "Taxi", paymentMethodId = card.id))
        }
        runBlocking { ledger.state.first { it.movements.size == 3 } }
        compose.setContent { PocketApp(ledger) }
        compose.waitUntilExactlyOneExists(hasText("Inicio"), 5_000)
        compose.onNodeWithText("Movimientos").performClick()
        compose.onNodeWithTag("history_search").performTextInput("fruta")
        compose.onNodeWithText("Mercado").assertExists()
        compose.onAllNodesWithText("Hotel").assertCountEquals(0)
        compose.onAllNodesWithText("Taxi").assertCountEquals(0)
        compose.onNodeWithTag("history_search").performTextClearance()

        compose.onNodeWithTag("filter_period").performClick()
        compose.onNodeWithTag("filter_period_option_1").performClick()
        compose.onNodeWithText("Hotel").assertExists()
        compose.onAllNodesWithText("Taxi").assertCountEquals(0)
        compose.onNodeWithTag("clear_filters").performClick()

        compose.onNodeWithTag("filter_pocket").performClick()
        compose.onNodeWithTag("filter_pocket_option_1").performClick()
        compose.onNodeWithText("Mercado").assertExists()
        compose.onAllNodesWithText("Hotel").assertCountEquals(0)
        compose.onAllNodesWithText("Taxi").assertCountEquals(0)
        compose.onNodeWithTag("clear_filters").performClick()

        compose.onNodeWithTag("filter_currency").performClick()
        compose.onNodeWithTag("filter_currency_option_1").performClick()
        compose.onNodeWithText("Taxi").assertExists()
        compose.onAllNodesWithText("Hotel").assertCountEquals(0)
        compose.onNodeWithTag("clear_filters").performClick()

        compose.onNodeWithTag("filter_method").performClick()
        compose.onNodeWithTag("filter_method_option_1").performClick()
        compose.onNodeWithText("Mercado").assertExists()
        compose.onAllNodesWithText("Hotel").assertCountEquals(0)
        compose.onAllNodesWithText("Taxi").assertCountEquals(0)
    }

    @Test
    fun movement_search_survives_saved_state_restoration() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val ledger = RoomPocketLedger(database, clock, zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val pocket = ledger.state.first { !it.needsOnboarding }.pockets.first()
            ledger.execute(
                LedgerCommand.AddMovement(
                    id = "market",
                    pocketId = pocket.pocket.id,
                    type = MovementType.EXPENSE,
                    accountingAmountMinor = 1_000,
                    occurredAtUtcMillis = clock.millis(),
                    localDate = LocalDate.of(2026, 2, 26),
                    merchant = "Mercado",
                    note = "fruta fresca",
                )
            )
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PocketApp(ledger.deliveringStateOnMain()) }
        compose.waitUntilExactlyOneExists(hasText("Movimientos"), 5_000)
        compose.onNodeWithText("Movimientos").performClick()
        compose.onNodeWithTag("history_search").performTextInput("fruta")

        restoration.emulateSavedInstanceStateRestore()

        compose.waitUntilExactlyOneExists(hasTestTag("history_search"), 5_000)
        compose.onNodeWithTag("history_search").assertTextContains("fruta")
        compose.onNodeWithText("Mercado").assertIsDisplayed()
    }

    @Test
    fun delete_supports_undo_and_permanent_expiry_through_the_UI() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val ledger = RoomPocketLedger(database, clock, zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val pocket = ledger.state.first { !it.needsOnboarding }.pockets.first()
            ledger.execute(LedgerCommand.AddMovement(id = "undo", pocketId = pocket.pocket.id, type = MovementType.EXPENSE,
                accountingAmountMinor = 1_000, occurredAtUtcMillis = clock.millis(), localDate = java.time.LocalDate.of(2026, 2, 26)))
        }
        compose.setContent { PocketApp(ledger, undoWindowMillis = 1_000) }
        compose.waitUntilExactlyOneExists(hasText("Inicio"), 5_000)
        compose.onNodeWithText("Movimientos").performClick()
        compose.onNodeWithText("-\u00A0SAR\u00A010.00").performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Deshacer"), 5_000)
        compose.onNodeWithText("Deshacer").performClick()
        compose.waitUntilExactlyOneExists(hasText("-\u00A0SAR\u00A010.00"), 5_000)

        compose.onNodeWithText("-\u00A0SAR\u00A010.00").performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Deshacer"), 5_000)
        compose.waitUntilDoesNotExist(hasText("Deshacer"), 5_000)
        compose.onAllNodesWithText("-\u00A0SAR\u00A010.00").assertCountEquals(0)
    }

    @Test
    fun launcher_shortcut_action_opens_the_expense_form_and_saves_a_movement() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        compose.setContent { PocketApp(ledger, openNewExpense = true) }
        compose.waitUntilExactlyOneExists(hasText("Nuevo gasto"), 5_000)
        compose.onNodeWithTag("movement_amount").performTextInput("12.34")
        compose.onNodeWithTag("movement_pocket_Supermercado").performClick()
        compose.onNodeWithText("Guardar gasto", substring = true).performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        val saved = runBlocking { ledger.state.first { it.movements.size == 1 }.movements.single() }
        assertEquals(1_234L, saved.accountingAmountMinor)
        assertEquals("Supermercado", saved.pocketName)
    }

    @Test
    fun catch_up_review_banner_routes_to_pockets_and_can_be_cleared() {
        val zone = ZoneId.of("Asia/Riyadh")
        val initialLedger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { initialLedger.execute(LedgerCommand.Initialize(100_000)) }
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-05-01T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.CatchUpPeriods(25)) }

        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Revisa el presupuesto de este periodo"), 5_000)
        compose.onNodeWithText("Revisar Pockets").performClick()
        compose.waitUntilExactlyOneExists(hasText("Marcar periodo como revisado"), 5_000)
        compose.onNodeWithText("Marcar periodo como revisado").performClick()
        compose.waitUntilDoesNotExist(hasText("Marcar periodo como revisado"), 5_000)
        assertEquals(false, runBlocking { ledger.state.first { it.currentPeriod?.needsReview == false }.currentPeriod!!.needsReview })
    }

    @Test
    fun launcher_shortcut_after_catch_up_records_against_the_new_current_period() {
        val zone = ZoneId.of("Asia/Riyadh")
        val initialLedger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { initialLedger.execute(LedgerCommand.Initialize(100_000)) }
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-05-01T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.CatchUpPeriods(25)) }
        val currentPeriodId = runBlocking { ledger.state.first { it.currentPeriod != null }.currentPeriod!!.id }

        compose.setContent { PocketApp(ledger, openNewExpense = true) }
        compose.waitUntilExactlyOneExists(hasText("Nuevo gasto"), 5_000)
        compose.onNodeWithTag("movement_amount").performTextInput("12.34")
        compose.onNodeWithTag("movement_pocket_Supermercado").performClick()
        compose.onNodeWithText("Guardar gasto", substring = true).performClick()

        val saved = runBlocking { ledger.state.first { it.movements.size == 1 }.movements.single() }
        assertEquals(currentPeriodId, saved.periodId)
    }

    @Test
    fun restore_confirmation_warns_before_replacing_initialized_data() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val sourceDatabase = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        val backup = try {
            val source = RoomPocketLedger(sourceDatabase, clock, zone)
            runBlocking {
                source.execute(LedgerCommand.Initialize(75_000))
                source.exportBackup()
            }
        } finally {
            sourceDatabase.close()
        }
        val target = RoomPocketLedger(database, clock, zone)
        runBlocking { target.execute(LedgerCommand.Initialize(10_000)) }
        var completionMessage: String? = null

        compose.setContent {
            PocketApp(
                ledger = target,
                restoreCandidate = backup,
                onRestoreCandidateHandled = {},
                onRestoreCompleted = { completionMessage = it },
            )
        }

        compose.waitUntilExactlyOneExists(
            hasText("Esta acción reemplazará los datos actuales y puede eliminar información anterior. No se puede deshacer."),
            5_000,
        )
        compose.onNodeWithText("Continuar sin backup").performClick()
        compose.onNodeWithText("Restaurar y reemplazar").performClick()
        compose.waitUntil(5_000) { runBlocking { target.state.first().newFundsMinor == 75_000L } }
        compose.waitUntil(5_000) { completionMessage?.startsWith("Backup restaurado:") == true }
    }

    /** A one-period backup with one Movement, exported from a separate database. */
    private fun singlePeriodBackupWithOneMovement(clock: Clock, zone: ZoneId): Pair<ByteArray, Int> {
        val sourceDatabase = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        return try {
            val source = RoomPocketLedger(sourceDatabase, clock, zone)
            runBlocking {
                source.execute(LedgerCommand.Initialize(75_000))
                val pocket = source.state.first { !it.needsOnboarding }.pockets.first().pocket
                source.execute(
                    LedgerCommand.AddMovement(
                        pocketId = pocket.id, type = MovementType.EXPENSE, accountingAmountMinor = 1_000,
                        occurredAtUtcMillis = clock.millis(), localDate = LocalDate.of(2026, 2, 26),
                    ),
                )
                val backup = source.exportBackup()
                backup to source.previewBackup(backup).pockets
            }
        } finally {
            sourceDatabase.close()
        }
    }

    @Test
    fun restore_preview_and_result_use_singular_counts() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val (backup, pockets) = singlePeriodBackupWithOneMovement(clock, zone)
        val target = RoomPocketLedger(database, clock, zone)
        runBlocking { target.execute(LedgerCommand.Initialize(10_000)) }
        // Capture already has a source app, so the result carries no capture reminder.
        val preferences = FakePreferences(AppPreferences(notificationSourcePackages = setOf("com.example.bank")))
        var completion: String? = null
        compose.setContent {
            PocketApp(ledger = target, preferences = preferences, restoreCandidate = backup, onRestoreCompleted = { completion = it })
        }

        compose.waitUntilExactlyOneExists(hasText("Versión 5: 1 periodo, $pockets Pockets y 1 movimiento."), 5_000)
        compose.onNodeWithText("Continuar sin backup").performClick()
        compose.onNodeWithText("Restaurar y reemplazar").performClick()
        compose.waitUntil(5_000) { completion != null }
        assertEquals("Backup restaurado: 1 periodo, $pockets Pockets y 1 movimiento.", completion)
    }

    @Test
    fun restore_result_says_capture_needs_its_source_apps_chosen_again_when_none_are_selected() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val (backup, _) = singlePeriodBackupWithOneMovement(clock, zone)
        // A fresh install restoring through onboarding: the backup does not carry the device's source apps.
        val target = RoomPocketLedger(database, clock, zone)
        var completion: String? = null
        compose.setContent {
            PocketApp(ledger = target, preferences = FakePreferences(), restoreCandidate = backup, onRestoreCompleted = { completion = it })
        }

        compose.waitUntilExactlyOneExists(hasText("Restaurar"), 5_000)
        compose.onNodeWithText("Restaurar").performClick()
        compose.waitUntil(5_000) { completion != null }
        val message = completion.orEmpty()
        assertTrue(message, message.startsWith("Backup restaurado:"))
        assertTrue(
            message,
            message.endsWith(
                " Si usabas la captura desde notificaciones, vuelve a elegir tus apps en " +
                    "Ajustes > Captura desde notificaciones; el backup no las incluye.",
            ),
        )
    }

    @Test
    fun restore_confirmation_disables_duplicate_submissions_until_the_result_arrives() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val ledger = RoomPocketLedger(database, clock, zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        val backup = runBlocking { ledger.exportBackup() }
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var attempts = 0
        val slowLedger = object : PocketLedger by ledger {
            override suspend fun restoreBackup(bytes: ByteArray): LedgerResult {
                attempts += 1
                started.complete(Unit)
                finish.await()
                return LedgerResult.Rejected("Fallo controlado")
            }
        }

        compose.setContent { PocketApp(ledger = slowLedger, restoreCandidate = backup) }
        compose.waitUntilExactlyOneExists(hasText("Restaurar y reemplazar"), 5_000)
        compose.onNodeWithText("Continuar sin backup").performClick()
        compose.onNodeWithText("Restaurar y reemplazar").performClick()
        compose.waitUntil(5_000) { started.isCompleted }
        compose.onNodeWithText("Restaurando…").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, attempts) }
        finish.complete(Unit)
        compose.waitUntilExactlyOneExists(hasText("Fallo controlado"), 5_000)
        compose.runOnIdle { assertEquals(1, attempts) }
    }

    @Test
    fun restore_confirmation_survives_saved_state_restoration() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        val backup = runBlocking { ledger.exportBackup() }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PocketApp(ledger = ledger, restoreCandidate = backup) }
        compose.waitUntilExactlyOneExists(hasText("Restaurar y reemplazar"), 5_000)
        compose.onNodeWithText("Continuar sin backup").performClick()

        restoration.emulateSavedInstanceStateRestore()

        compose.waitUntilExactlyOneExists(hasText("Confirmar restauración"), 5_000)
        compose.onNodeWithText("Restaurar y reemplazar").assertIsEnabled()
    }

    @Test
    fun recreation_cancels_an_in_flight_restore_without_leaving_the_action_locked() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        val backup = runBlocking { ledger.exportBackup() }
        val started = CompletableDeferred<Unit>()
        var attempts = 0
        val canceledLedger = object : PocketLedger by ledger {
            override suspend fun restoreBackup(bytes: ByteArray): LedgerResult {
                attempts += 1
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PocketApp(ledger = canceledLedger, restoreCandidate = backup) }
        compose.waitUntilExactlyOneExists(hasText("Restaurar y reemplazar"), 5_000)
        compose.onNodeWithText("Continuar sin backup").performClick()
        compose.onNodeWithText("Restaurar y reemplazar").performClick()
        compose.waitUntil(5_000) { started.isCompleted }

        restoration.emulateSavedInstanceStateRestore()

        compose.waitUntilExactlyOneExists(hasText("Restaurar y reemplazar"), 5_000)
        compose.onNodeWithText("Restaurar y reemplazar").assertIsEnabled()
        compose.runOnIdle { assertEquals(1, attempts) }
    }

    @Test
    fun restoring_an_expired_backup_catches_up_before_returning_to_the_app() {
        val zone = ZoneId.of("Asia/Riyadh")
        val sourceDatabase = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        val backup = try {
            val source = RoomPocketLedger(
                sourceDatabase,
                Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
                zone,
            )
            runBlocking {
                source.execute(LedgerCommand.Initialize(75_000))
                source.exportBackup()
            }
        } finally {
            sourceDatabase.close()
        }
        val target = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-05-01T09:00:00Z"), zone),
            zone,
        )
        runBlocking { target.execute(LedgerCommand.Initialize(10_000)) }
        val preferences = FakePreferences()
        var restoreHandled = false
        compose.setContent {
            PocketApp(
                ledger = target,
                preferences = preferences,
                restoreCandidate = backup,
                onRestoreCandidateHandled = { restoreHandled = true },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("Restaurar y reemplazar"), 5_000)
        compose.onNodeWithText("Continuar sin backup").performClick()
        compose.onNodeWithText("Restaurar y reemplazar").performClick()

        compose.waitUntil(10_000) { restoreHandled }
        compose.waitUntil(10_000) {
            runBlocking {
                target.state.first().let { state -> state.currentPeriod != null && state.periods.size == 3 }
            }
        }
        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        val restored = runBlocking { target.state.first() }
        assertEquals(LocalDate.of(2026, 4, 25), restored.currentPeriod!!.start)
        assertEquals(listOf(false, false, true), restored.periods.map { it.needsReview })
    }

    @Test
    fun preference_failure_after_committed_restore_is_reported_as_a_success_warning() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val sourceDatabase = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        val backup = try {
            val source = RoomPocketLedger(sourceDatabase, clock, zone)
            runBlocking {
                source.execute(LedgerCommand.Initialize(75_000))
                source.exportBackup()
            }
        } finally {
            sourceDatabase.close()
        }
        val target = RoomPocketLedger(database, clock, zone)
        runBlocking { target.execute(LedgerCommand.Initialize(10_000)) }
        val values = MutableStateFlow(AppPreferences())
        val failingPreferences = object : PreferencesStore {
            override val state = values
            override suspend fun setFuturePeriodStartDay(day: Int) = throw java.io.IOException("disk full")
            override suspend fun setReminder(enabled: Boolean, time: LocalTime) = Unit
            override suspend fun setOnlineFxEnabled(enabled: Boolean) = Unit
            override suspend fun setDefaultExpenseCurrency(currency: SupportedCurrency) = Unit
        }
        var completion: String? = null
        var handled = false
        compose.setContent {
            PocketApp(
                ledger = target,
                preferences = failingPreferences,
                restoreCandidate = backup,
                onRestoreCompleted = { completion = it },
                onRestoreCandidateHandled = { handled = true },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("Restaurar y reemplazar"), 5_000)
        compose.onNodeWithText("Continuar sin backup").performClick()
        compose.onNodeWithText("Restaurar y reemplazar").performClick()

        compose.waitUntil(5_000) { handled }
        assertEquals(75_000L, runBlocking { target.state.first().newFundsMinor })
        assertTrue(completion?.contains("Backup restaurado:") == true)
        assertTrue(completion?.contains("No se pudieron aplicar todos los ajustes restaurados") == true)
    }

    @Test
    fun document_failures_are_reported_through_the_public_UI() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        var handled = false

        compose.setContent {
            PocketApp(
                ledger = ledger,
                operationMessage = "No se pudo crear el backup.",
                onOperationMessageHandled = { handled = true },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("No se pudo crear el backup."), 5_000)
        assertEquals(false, handled)
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitUntil(5_000) { handled }
    }

    @Test
    fun onboarding_document_failure_stays_visible_and_retries_only_that_operation() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        var retries = 0

        compose.setContent {
            PocketApp(
                ledger = ledger,
                operationMessage = "No se pudo leer el backup.",
                operationRetryLabel = "Reintentar",
                onRetryOperation = { retries += 1 },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("No se pudo leer el backup."), 5_000)
        compose.onNodeWithText("Configura tu primer periodo").assertExists()
        compose.onNodeWithText("Reintentar").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun no_period_export_failure_and_canceled_picker_are_acknowledgeable_without_error_retry() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        val message = mutableStateOf<String?>("No se pudo crear el backup.")
        compose.setContent {
            PocketApp(
                ledger = ledger,
                operationMessage = message.value,
                onOperationMessageHandled = { message.value = null },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("Configura tu primer periodo"), 5_000)
        compose.waitUntilExactlyOneExists(hasText("No se pudo crear el backup."), 5_000)
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitUntilDoesNotExist(hasText("No se pudo crear el backup."), 5_000)
        compose.runOnIdle { message.value = "Selección de backup cancelada." }
        compose.waitUntilExactlyOneExists(hasText("Selección de backup cancelada."), 5_000)
        compose.onNodeWithText("Operación de documentos").assertIsDisplayed()
        compose.onAllNodesWithText("Reintentar").assertCountEquals(0)
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitUntilDoesNotExist(hasText("Selección de backup cancelada."), 5_000)
    }

    @Test
    fun share_failure_retry_invokes_only_share_and_success_clears_the_feedback() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        val message = mutableStateOf<String?>("No se pudo compartir el backup.")
        var shareAttempts = 0
        compose.setContent {
            PocketApp(
                ledger = ledger,
                operationMessage = message.value,
                operationRetryLabel = "Reintentar",
                onRetryOperation = {
                    shareAttempts += 1
                    message.value = null
                },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("Configura tu primer periodo"), 5_000)
        compose.waitUntilExactlyOneExists(hasText("No se pudo compartir el backup."), 5_000)
        compose.onNodeWithText("Reintentar").performClick()

        compose.waitUntilDoesNotExist(hasText("No se pudo compartir el backup."), 5_000)
        compose.runOnIdle { assertEquals(1, shareAttempts) }
    }

    @Test
    fun data_settings_exposes_backup_sharing_as_a_distinct_operation() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        var shares = 0
        compose.setContent {
            val state = ledger.state.collectAsState(initial = null).value
            state?.let {
                SettingsScreen(
                    state = it,
                    ledger = ledger,
                    preferences = AppPreferences(),
                    preferencesStore = null,
                    reminderScheduler = null,
                    onCreateBackup = {},
                    onShareBackup = { shares += 1 },
                    onCreateCsv = {},
                    onPickBackup = {},
                    onRequestNotificationPermission = {},
                    padding = PaddingValues(),
                    section = SettingsSection.DATA,
                    onSectionChange = {},
                )
            }
        }

        compose.waitUntilExactlyOneExists(hasTestTag("settings_list"), 5_000)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Compartir backup"))
        compose.onNodeWithText("Compartir backup").performClick()

        compose.runOnIdle { assertEquals(1, shares) }
        compose.onNodeWithTag("settings_list").performScrollToNode(
            hasText("El backup y el CSV no están cifrados. El CSV no sirve para restaurar."),
        )
        compose.onNodeWithText("El backup y el CSV no están cifrados. El CSV no sirve para restaurar.").assertIsDisplayed()
    }

    @Test
    fun new_pocket_offers_nine_generated_icons_and_persists_the_selection() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasText("Crear Pocket"))
        compose.onNodeWithText("Crear Pocket").performClick()
        listOf(
            "supermarket", "restaurant", "transport", "university", "health",
            "travel", "leisure", "gifts", "emergency",
        ).forEach { key -> compose.onNodeWithTag("pocket_icon_$key").assertExists() }
        compose.onNodeWithTag("pocket_name").performTextInput("Vacaciones")
        compose.onNodeWithTag("pocket_icon_travel").performClick()
        compose.onNodeWithText("Guardar Pocket").performClick()

        val created = runBlocking {
            ledger.state.first { state -> state.pockets.any { it.pocket.name == "Vacaciones" } }
                .pockets.first { it.pocket.name == "Vacaciones" }
        }
        assertEquals(PocketIconKey.TRAVEL, created.pocket.iconKey)
    }

    @Test
    fun retired_current_period_pocket_is_visible_without_edit_actions() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val pocket = ledger.state.first { !it.needsOnboarding }.pockets.first { it.pocket.name == "Viajes" }.pocket
            ledger.execute(LedgerCommand.ArchivePocket(pocket.id))
        }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasText("Retirado este periodo"))
        compose.onNodeWithText("Retirado este periodo").assertIsDisplayed()
        compose.onNodeWithTag("retired_Viajes").performClick()
        compose.onNodeWithText("Pocket retirado").assertIsDisplayed()
        compose.onAllNodesWithText("Editar Pocket").assertCountEquals(0)
        compose.onAllNodesWithText("Guardar presupuesto").assertCountEquals(0)
    }

    @Test
    fun a_retired_Pocket_remains_visible_with_spending_and_refunds_in_history() {
        val zone = ZoneId.of("Asia/Riyadh")
        val firstLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking {
            firstLedger.execute(LedgerCommand.Initialize(100_000))
            val state = firstLedger.state.first { !it.needsOnboarding }
            val pocket = state.pockets.first { it.pocket.name == "Viajes" }.pocket
            firstLedger.execute(
                LedgerCommand.AddMovement(
                    "retired-expense",
                    pocket.id,
                    MovementType.EXPENSE,
                    2_000,
                    Instant.parse("2026-02-26T09:00:00Z").toEpochMilli(),
                    LocalDate.of(2026, 2, 26),
                )
            )
            firstLedger.execute(
                LedgerCommand.AddMovement(
                    "retired-refund",
                    pocket.id,
                    MovementType.REFUND,
                    500,
                    Instant.parse("2026-02-26T09:01:00Z").toEpochMilli(),
                    LocalDate.of(2026, 2, 26),
                )
            )
            firstLedger.execute(LedgerCommand.ArchivePocket(pocket.id))
            firstLedger.execute(LedgerCommand.CreateNextPeriod())
        }
        val currentLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-03-26T09:00:00Z"), zone),
            zone,
        )
        compose.setContent { PocketApp(currentLedger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("pockets_list"), 5_000)
        compose.onNodeWithText("25 feb – 24 mar 2026").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasText("Retirado este periodo"))

        compose.onNodeWithText("Retirado este periodo").assertIsDisplayed()
        compose.onNodeWithText("Gastos SAR 20.00").assertIsDisplayed()
        compose.onNodeWithText("Reembolsos SAR 5.00").assertIsDisplayed()
        compose.onAllNodesWithText("Restaurar").assertCountEquals(0)
    }

    @Test
    fun historical_period_uses_its_snapshots_and_exposes_only_read_only_details() {
        val zone = ZoneId.of("Asia/Riyadh")
        val firstPeriodLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking {
            firstPeriodLedger.execute(LedgerCommand.Initialize(100_000))
            val firstState = firstPeriodLedger.state.first { !it.needsOnboarding }
            val pocket = firstState.pockets.first { it.pocket.name == "Viajes" }.pocket
            val releasedPocket = firstState.pockets.first { it.pocket.name == "Ocio" }.pocket
            firstPeriodLedger.execute(
                LedgerCommand.UpsertPocket(
                    id = pocket.id,
                    name = pocket.name,
                    rolloverEnabled = true,
                    iconKey = pocket.iconKey,
                )
            )
            firstPeriodLedger.execute(
                LedgerCommand.UpsertPocket(
                    id = releasedPocket.id,
                    name = releasedPocket.name,
                    rolloverEnabled = true,
                    iconKey = releasedPocket.iconKey,
                )
            )
            firstPeriodLedger.execute(LedgerCommand.SetAllocation(firstState.currentPeriod!!.id, pocket.id, 10_000))
            firstPeriodLedger.execute(LedgerCommand.SetAllocation(firstState.currentPeriod.id, releasedPocket.id, 5_000))
            firstPeriodLedger.execute(LedgerCommand.CreateNextPeriod())
        }

        val middlePeriodLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-03-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking {
            val middleState = middlePeriodLedger.state.first { it.currentPeriod?.start == LocalDate.of(2026, 3, 25) }
            val pocket = middleState.pockets.first { it.pocket.name == "Viajes" }.pocket
            middlePeriodLedger.execute(
                LedgerCommand.AddMovement(
                    id = "historical-expense",
                    pocketId = pocket.id,
                    type = MovementType.EXPENSE,
                    accountingAmountMinor = 2_000,
                    occurredAtUtcMillis = Instant.parse("2026-03-26T09:00:00Z").toEpochMilli(),
                    localDate = LocalDate.of(2026, 3, 26),
                )
            )
            middlePeriodLedger.execute(
                LedgerCommand.AddMovement(
                    id = "historical-refund",
                    pocketId = pocket.id,
                    type = MovementType.REFUND,
                    accountingAmountMinor = 500,
                    occurredAtUtcMillis = Instant.parse("2026-03-26T09:01:00Z").toEpochMilli(),
                    localDate = LocalDate.of(2026, 3, 26),
                )
            )
            val releasedPocket = middleState.pockets.first { it.pocket.name == "Ocio" }.pocket
            middlePeriodLedger.execute(LedgerCommand.ArchivePocket(releasedPocket.id))
            middlePeriodLedger.execute(LedgerCommand.CreateNextPeriod())
        }

        val currentLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-04-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking {
            val pocket = currentLedger.state.first { it.currentPeriod?.start == LocalDate.of(2026, 4, 25) }
                .pockets.first { it.pocket.name == "Viajes" }.pocket
            currentLedger.execute(LedgerCommand.ArchivePocket(pocket.id))
        }
        compose.setContent { PocketApp(currentLedger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("pockets_list"), 5_000)
        compose.onNodeWithText("25 mar – 24 abr 2026").performClick()
        compose.onNodeWithText("Vista histórica · Solo lectura").assertIsDisplayed()
        compose.onNodeWithText("Moneda del periodo · SAR").assertIsDisplayed()
        compose.onNodeWithText("Asignado").assertIsDisplayed()
        // Viajes received SAR 100.00 of rollover and spent SAR 20.00 less a SAR 5.00 refund; Ocio's rollover was released.
        compose.onNodeWithText("Disponible = asignado + SAR 100.00 de rollover − SAR 15.00 gastado").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("SAR 950.00 sin asignar").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Viajes"))
        compose.onNodeWithTag("pocket_Viajes").assertIsDisplayed()
        compose.onAllNodesWithText("Crear Pocket").assertCountEquals(0)
        compose.onAllNodesWithText("Restaurar").assertCountEquals(0)

        compose.onNodeWithTag("pocket_Viajes").performClick()
        compose.onNodeWithText("Detalle histórico").assertIsDisplayed()
        compose.onNodeWithText("Presupuesto: SAR 100.00").assertIsDisplayed()
        compose.onNodeWithText("Rollover recibido: SAR 100.00").assertIsDisplayed()
        compose.onNodeWithText("Gastos: SAR 20.00").assertIsDisplayed()
        compose.onNodeWithText("Reembolsos: SAR 5.00").assertIsDisplayed()
        compose.onNodeWithText("Rollover liberado: SAR 0.00").assertIsDisplayed()
        compose.onNodeWithText("Disponibilidad final: SAR 185.00").assertIsDisplayed()
        compose.onAllNodesWithText("Guardar presupuesto").assertCountEquals(0)
        compose.onAllNodesWithText("Editar Pocket").assertCountEquals(0)
        compose.onAllNodesWithText("Archivar Pocket").assertCountEquals(0)
        compose.onAllNodesWithText("Subir").assertCountEquals(0)
        compose.onAllNodesWithText("Bajar").assertCountEquals(0)
        compose.onAllNodesWithText("Aplicar rollover").assertCountEquals(0)
        compose.onNodeWithText("Cerrar").performClick()

        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("retired_Ocio"))
        compose.onNodeWithTag("retired_Ocio").performClick()
        compose.onNodeWithText("Rollover liberado: SAR 50.00").assertIsDisplayed()
        compose.onNodeWithText("Disponibilidad final: SAR 0.00").assertIsDisplayed()
    }

    @Test
    fun period_owned_amounts_use_their_accounting_currency_without_exposing_currency_controls() {
        val zone = ZoneId.of("Asia/Riyadh")
        val firstLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking {
            firstLedger.execute(LedgerCommand.Initialize(100_000))
            val firstState = firstLedger.state.first { !it.needsOnboarding }
            val first = firstState.currentPeriod!!
            val pocket = firstState.pockets.first { it.pocket.name == "Viajes" }.pocket
            firstLedger.execute(LedgerCommand.SetAllocation(first.id, pocket.id, 10_000))
            firstLedger.execute(
                LedgerCommand.ScheduleCurrencyChange(
                    com.aif31.pocket.domain.SupportedCurrency.MXN,
                    "2",
                    first.endExclusive,
                    "TEST",
                )
            )
            firstLedger.execute(LedgerCommand.CreateNextPeriod())
            firstLedger.execute(
                LedgerCommand.AddMovement(
                    id = "mxn-movement",
                    pocketId = pocket.id,
                    type = MovementType.EXPENSE,
                    accountingAmountMinor = 2_000,
                    occurredAtUtcMillis = Instant.parse("2026-03-26T09:00:00Z").toEpochMilli(),
                    localDate = LocalDate.of(2026, 3, 26),
                    originalCurrencyCode = "MXN",
                )
            )
        }
        val currentLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-03-26T09:00:00Z"), zone),
            zone,
        )
        compose.setContent { PocketApp(currentLedger) }

        compose.waitUntilExactlyOneExists(hasText("MXN 180.00"), 5_000)
        compose.onNodeWithText("MXN 180.00").assertIsDisplayed()
        compose.onNodeWithTag("contextual_add").performClick()
        compose.waitUntilExactlyOneExists(hasText("Guardar gasto · MXN 0.00"), 5_000)
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Más detalles"))
        compose.onNodeWithText("Más detalles").performClick()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Fecha (AAAA-MM-DD)"))
        compose.onNodeWithText("Fecha (AAAA-MM-DD)").performTextReplacement("2026-02-26")
        compose.waitUntilExactlyOneExists(hasText("Guardar gasto · SAR 0.00"), 5_000)
        compose.onNodeWithContentDescription("Cerrar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("pockets_list"), 5_000)
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasText("Presupuesto MXN\u00A0200.00"))
        compose.onNodeWithText("Presupuesto MXN\u00A0200.00").assertIsDisplayed()
        compose.onAllNodesWithText("Cambiar moneda", substring = true).assertCountEquals(0)

        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("period_selector"))
        compose.onNodeWithTag("period_selector").performScrollToNode(hasText("25 feb – 24 mar 2026"))
        compose.onNodeWithText("25 feb – 24 mar 2026").performClick()
        compose.onNodeWithText("Moneda del periodo · SAR").assertIsDisplayed()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasText("Presupuesto SAR\u00A0100.00"))
        compose.onNodeWithText("Presupuesto SAR\u00A0100.00").assertIsDisplayed()

        compose.onNodeWithText("Movimientos").performClick()
        compose.waitUntilExactlyOneExists(hasText("-\u00A0MXN\u00A020.00"), 5_000)
        compose.onNodeWithText("-\u00A0MXN\u00A020.00").assertIsDisplayed()
    }

    @Test
    fun zero_allocation_is_an_empty_input_with_a_zero_placeholder() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Viajes"))
        compose.onNodeWithTag("pocket_Viajes").performClick()
        compose.onNodeWithTag("allocation_amount").assertTextContains("0.00")
        compose.onNodeWithTag("allocation_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
        )
        compose.onNodeWithTag("allocation_amount").performClick()
        compose.onNodeWithTag("allocation_amount").performTextInput("25.00")
        compose.onNodeWithTag("allocation_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("25.00"))
        )
        compose.onNodeWithText("Guardar presupuesto").performClick()

        val savedBudget = runBlocking {
            ledger.state.first { state -> state.pockets.any { it.pocket.name == "Viajes" && it.budgetMinor == 2_500L } }
                .pockets.first { it.pocket.name == "Viajes" }.budgetMinor
        }
        assertEquals(2_500L, savedBudget)
    }

    @Test
    fun untouched_empty_allocation_shows_validation_without_saving() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Viajes"))
        compose.onNodeWithTag("pocket_Viajes").performClick()
        compose.onNodeWithTag("allocation_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
        )
        compose.onNodeWithText("Guardar presupuesto").performClick()

        compose.waitUntilExactlyOneExists(hasText("Escribe un presupuesto válido"), 5_000)
        compose.onNodeWithTag("allocation_amount").assertExists()
        val savedBudget = runBlocking {
            ledger.state.first().pockets.first { it.pocket.name == "Viajes" }.budgetMinor
        }
        assertEquals(0L, savedBudget)

        compose.onNodeWithTag("allocation_amount").performTextReplacement("12,50")
        compose.onNodeWithText("Guardar presupuesto").performClick()
        compose.waitUntil(5_000) {
            runBlocking { ledger.state.first().pockets.first { it.pocket.name == "Viajes" }.budgetMinor == 1_250L }
        }
        assertEquals(1_250L, runBlocking { ledger.state.first().pockets.first { it.pocket.name == "Viajes" }.budgetMinor })
    }

    @Test
    fun first_focus_selects_an_existing_allocation_so_typing_replaces_it() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val state = ledger.state.first { !it.needsOnboarding }
            val pocket = state.pockets.first { it.pocket.name == "Viajes" }.pocket
            ledger.execute(LedgerCommand.SetAllocation(state.currentPeriod!!.id, pocket.id, 10_000))
        }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Pockets"), 5_000)
        compose.onNodeWithText("Pockets").performClick()
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasTestTag("pocket_Viajes"))
        compose.onNodeWithTag("pocket_Viajes").performClick()
        compose.onNodeWithTag("allocation_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("100.00"))
        )
        compose.onNodeWithTag("allocation_amount").assertIsFocused()
        compose.onNodeWithTag("allocation_amount").performTextInput("250.00")
        compose.onNodeWithTag("allocation_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("250.00"))
        )
        compose.onNodeWithText("Guardar presupuesto").performClick()

        val savedBudget = runBlocking {
            ledger.state.first { state -> state.pockets.any { it.pocket.name == "Viajes" && it.budgetMinor == 25_000L } }
                .pockets.first { it.pocket.name == "Viajes" }.budgetMinor
        }
        assertEquals(25_000L, savedBudget)
    }

    @Test
    fun transition_period_identifies_its_daily_pace_comparison() {
        val zone = ZoneId.of("Asia/Riyadh")
        val firstPeriodLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone),
            zone,
        )
        runBlocking {
            firstPeriodLedger.execute(LedgerCommand.Initialize(20_000))
            val firstState = firstPeriodLedger.state.first { !it.needsOnboarding }
            firstPeriodLedger.execute(
                LedgerCommand.AddMovement(
                    id = "transition-ui-previous-spend",
                    pocketId = firstState.pockets.first().pocket.id,
                    type = MovementType.EXPENSE,
                    accountingAmountMinor = 1_000,
                    occurredAtUtcMillis = Instant.parse("2026-02-26T09:00:00Z").toEpochMilli(),
                    localDate = LocalDate.of(2026, 2, 26),
                ),
            )
            firstPeriodLedger.execute(LedgerCommand.CreateNextPeriod(startDay = 10))
        }
        val transitionLedger = RoomPocketLedger(
            database,
            Clock.fixed(Instant.parse("2026-03-26T09:00:00Z"), zone),
            zone,
        )
        compose.setContent { PocketApp(transitionLedger) }

        compose.waitUntilExactlyOneExists(hasTestTag("dashboard_list"), 10_000)
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Periodo de transición"))
        compose.onNodeWithText("Periodo de transición").assertIsDisplayed()
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasContentDescription("Mostrar métricas del periodo"))
        compose.onNodeWithContentDescription("Mostrar métricas del periodo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Mostrar métricas del periodo").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntilExactlyOneExists(hasText("Ocultar detalles"), 5_000)
        compose.onNodeWithTag("dashboard_list").performScrollToNode(hasText("Promedio diario del periodo anterior"))
        compose.onNodeWithText("Promedio diario del periodo anterior").assertIsDisplayed()
        compose.onNodeWithText("Pockets").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("pockets_list"), 10_000)
        compose.onNodeWithTag("pockets_list").performScrollToNode(hasText("Periodo de transición"))
        compose.onNodeWithText("Periodo de transición").assertIsDisplayed()
    }

    @Test
    fun notification_review_prefills_normalized_fields_and_stays_unavailable_if_it_expires() {
        val zone = ZoneId.of("Asia/Riyadh")
        val instant = Instant.parse("2026-02-26T09:00:00Z")
        val ledger = RoomPocketLedger(database, Clock.fixed(instant, zone), zone)
        val suggestionId = runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            NotificationSuggestionStore(database, Clock.fixed(instant, zone)).ingest(
                sourcePackage = "synthetic.payments",
                notificationIdentity = "review-1",
                postedAtUtcMillis = instant.toEpochMilli(),
                payment = ParsedPayment(2_500, SupportedCurrency.SAR, "Tienda"),
            )
            ledger.state.first { it.movementSuggestions.isNotEmpty() }.movementSuggestions.single().id
        }
        compose.setContent { PocketApp(ledger) }

        compose.waitUntilExactlyOneExists(hasText("Movimientos"), 5_000)
        compose.onNodeWithText("Movimientos").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("movement_suggestion"), 5_000)
        compose.onNodeWithTag("movement_suggestion").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("movement_amount"), 5_000)
        compose.onNodeWithTag("movement_amount").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("25.00"))
        )
        compose.onNodeWithTag("movement_currency_SAR").assertIsSelected()
        compose.onNodeWithTag("movement_form").performScrollToNode(hasText("Más detalles"))
        compose.onNodeWithText("Más detalles").performClick()
        compose.onNodeWithText("Comercio (opcional)").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("Tienda"))
        )

        runBlocking { ledger.execute(LedgerCommand.RejectSuggestion(suggestionId)) }

        compose.waitUntilExactlyOneExists(hasText("Sugerencia no disponible"), 5_000)
        compose.onNodeWithText("Esta sugerencia ya fue revisada o expiró.").assertIsDisplayed()
        compose.onAllNodesWithText("Nuevo gasto").assertCountEquals(0)
    }

    private class FakePreferences(initial: AppPreferences = AppPreferences()) : PreferencesStore {
        private val values = MutableStateFlow(initial)
        override val state = values
        val current: AppPreferences get() = values.value
        override suspend fun setFuturePeriodStartDay(day: Int) { values.value = values.value.copy(futurePeriodStartDay = day) }
        override suspend fun setReminder(enabled: Boolean, time: LocalTime) { values.value = values.value.copy(reminderEnabled = enabled, reminderTime = time) }
        override suspend fun acknowledgePlaintextBackup() { values.value = values.value.copy(plaintextBackupAcknowledged = true) }
        override suspend fun setOnlineFxEnabled(enabled: Boolean) { values.value = values.value.copy(onlineFxEnabled = enabled) }
        override suspend fun setDefaultExpenseCurrency(currency: com.aif31.pocket.domain.SupportedCurrency) {
            values.value = values.value.copy(defaultExpenseCurrency = currency)
        }
        override suspend fun setNotificationSourcePackages(packages: Set<String>) {
            values.value = values.value.copy(notificationSourcePackages = packages)
        }
    }

    @Test
    fun archived_pocket_history_filter_keeps_its_identity_after_catalog_reorder() {
        val zone = ZoneId.of("Asia/Riyadh")
        val clock = Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone)
        val ledger = RoomPocketLedger(database, clock, zone)
        val (archivedId, movedId) = runBlocking {
            ledger.execute(LedgerCommand.Initialize(100_000))
            val catalog = ledger.state.first { !it.needsOnboarding }.pocketCatalog
            val archived = catalog[1]
            val moved = catalog[2]
            ledger.execute(LedgerCommand.AddMovement(
                id = "archived-history", pocketId = archived.id, type = MovementType.EXPENSE,
                accountingAmountMinor = 1_000, occurredAtUtcMillis = clock.millis(),
                localDate = LocalDate.of(2026, 2, 26), merchant = "Histórico",
            ))
            ledger.execute(LedgerCommand.AddMovement(
                id = "other-history", pocketId = moved.id, type = MovementType.EXPENSE,
                accountingAmountMinor = 2_000, occurredAtUtcMillis = clock.millis() + 1,
                localDate = LocalDate.of(2026, 2, 26), merchant = "Otro",
            ))
            ledger.execute(LedgerCommand.ArchivePocket(archived.id))
            ledger.execute(LedgerCommand.CreateNextPeriod())
            archived.id to moved.id
        }
        compose.setContent { PocketApp(ledger) }
        compose.waitUntilExactlyOneExists(hasText("Movimientos"), 5_000)
        compose.onNodeWithText("Movimientos").performClick()
        compose.onNodeWithTag("filter_pocket").performClick()
        compose.onNodeWithTag("filter_pocket_option_2").performClick()
        compose.onNodeWithText("Histórico").assertExists()
        compose.onAllNodesWithText("Otro").assertCountEquals(0)

        runBlocking { assertEquals(LedgerResult.Success, ledger.execute(LedgerCommand.MovePocket(movedId, -1))) }
        compose.waitUntil(5_000) { runBlocking { ledger.state.first().pocketCatalog.first().id == movedId } }
        compose.onNodeWithText("Histórico").assertExists()
        compose.onAllNodesWithText("Otro").assertCountEquals(0)
        assertEquals(archivedId, runBlocking { ledger.state.first().movements.first { it.id == "archived-history" }.pocketId })
    }

    @Test
    fun safety_export_failure_can_be_retried_and_success_unlocks_replacement() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        val backup = runBlocking { ledger.exportBackup() }
        val message = mutableStateOf<String?>(null)
        val exportSucceeded = mutableStateOf<Boolean?>(null)
        var attempts = 0
        compose.setContent {
            PocketApp(
                ledger = ledger,
                restoreCandidate = backup,
                operationMessage = message.value,
                backupExportSucceeded = exportSucceeded.value,
                onBackupExportResultHandled = { exportSucceeded.value = null },
                onOperationMessageHandled = { message.value = null },
                onCreateBackup = {
                    attempts++
                    exportSucceeded.value = attempts != 1
                    message.value = if (attempts == 1) "Creación de backup cancelada." else "Backup creado."
                },
            )
        }

        compose.waitUntilExactlyOneExists(hasText("Confirmar restauración"), 5_000)
        compose.onNodeWithText("Restaurar y reemplazar").assertIsNotEnabled()
        compose.onNodeWithText("Crear backup de seguridad").performClick()
        compose.waitUntilExactlyOneExists(hasText("Creación de backup cancelada."), 5_000)
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitUntilExactlyOneExists(hasText("El backup de seguridad no se completó."), 5_000)
        compose.onNodeWithText("Restaurar y reemplazar").assertIsNotEnabled()
        compose.onNodeWithText("Crear backup de seguridad").performClick()
        compose.waitUntilExactlyOneExists(hasText("Backup creado."), 5_000)
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Backup de seguridad creado."), 5_000)
        compose.onNodeWithText("Restaurar y reemplazar").assertIsEnabled()
        compose.runOnIdle { assertEquals(2, attempts) }
    }

    @Test
    fun canceling_first_safety_export_disclosure_keeps_restore_locked() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        val backup = runBlocking { ledger.exportBackup() }
        var creates = 0
        compose.setContent {
            PocketApp(ledger, preferences = FakePreferences(), restoreCandidate = backup, onCreateBackup = { creates++ })
        }
        compose.waitUntilExactlyOneExists(hasText("Confirmar restauración"), 5_000)
        compose.onNodeWithText("Crear backup de seguridad").performClick()
        compose.onNodeWithText("Backup en texto claro").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("El backup de seguridad no se completó.").assertIsDisplayed()
        compose.onNodeWithText("Restaurar y reemplazar").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(0, creates) }
    }

    @Test
    fun reminder_permission_offers_android_settings_after_a_refusal_android_will_not_explain() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        val application = ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(application).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        // A permanent denial: the last request was refused and Android offers no rationale.
        application.getSharedPreferences("notification_permission", Context.MODE_PRIVATE).edit()
            .putBoolean("unexplained_refusal", true).commit()
        val preferences = FakePreferences()
        val scheduler = FakeReminderScheduler().apply { nextStatus = ReminderStatus.PermissionRequired }
        compose.setContent { PocketApp(ledger, preferences = preferences, reminderScheduler = scheduler) }

        compose.waitUntilExactlyOneExists(hasText("Ajustes"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("Recordatorio diario").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("reminder_switch"))
        compose.onNodeWithTag("reminder_switch").performClick()
        compose.waitUntilExactlyOneExists(hasText("Permiso necesario"), 5_000)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText(OPEN_NOTIFICATION_SETTINGS))
        compose.onNodeWithText(OPEN_NOTIFICATION_SETTINGS).performClick()
        val intent = org.robolectric.Shadows.shadowOf(application).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
    }

    @Test
    fun reminder_settings_reports_permission_and_scheduler_failure_then_recovers() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        val preferences = FakePreferences()
        val scheduler = FakeReminderScheduler().apply { nextStatus = ReminderStatus.PermissionRequired }
        compose.setContent { PocketApp(ledger, preferences = preferences, reminderScheduler = scheduler) }

        compose.waitUntilExactlyOneExists(hasText("Ajustes"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("Recordatorio diario").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("reminder_switch"))
        compose.onNodeWithTag("reminder_switch").performClick()
        compose.waitUntilExactlyOneExists(hasText("Permiso necesario"), 5_000)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Revisar permiso"))
        compose.onNodeWithText("Revisar permiso").assertIsDisplayed()

        scheduler.nextStatus = ReminderStatus.Failed
        compose.onNodeWithText("Guardar horario").performClick()
        compose.waitUntilExactlyOneExists(hasText("No se pudo programar"), 5_000)
        scheduler.nextStatus = ReminderStatus.Scheduled
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Reintentar"))
        compose.onNodeWithText("Reintentar").performClick()
        compose.waitUntilExactlyOneExists(hasText("Programado"), 5_000)
    }

    @Test
    fun restored_reminder_is_shown_as_awaiting_device_confirmation() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        compose.setContent {
            val state = ledger.state.collectAsState(initial = null).value
            state?.let {
                SettingsScreen(
                    state = it, ledger = ledger,
                    preferences = AppPreferences(reminderAwaitingConfirmation = true),
                    preferencesStore = null, reminderScheduler = FakeReminderScheduler(),
                    onCreateBackup = {}, onCreateCsv = {}, onPickBackup = {},
                    onRequestNotificationPermission = {}, padding = PaddingValues(),
                    section = SettingsSection.REMINDERS, onSectionChange = {},
                )
            }
        }
        compose.waitUntilExactlyOneExists(hasText("Desactivado · confirma en este dispositivo"), 5_000)
        compose.onNodeWithText("La entrega es aproximada y puede retrasarse según el dispositivo.").assertExists()
    }

    @Test
    fun permission_result_rechecks_reminder_status_without_reopening_settings() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        val preferences = FakePreferences()
        val scheduler = FakeReminderScheduler().apply { nextStatus = ReminderStatus.PermissionRequired }
        val permissionRevision = mutableStateOf(0)
        compose.setContent {
            PocketApp(
                ledger, preferences = preferences, reminderScheduler = scheduler,
                notificationPermissionRevision = permissionRevision.value,
                onRequestNotificationPermission = { permissionRevision.value++ },
            )
        }
        compose.waitUntilExactlyOneExists(hasText("Ajustes"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("Recordatorio diario").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("reminder_switch"))
        compose.onNodeWithTag("reminder_switch").performClick()
        compose.waitUntilExactlyOneExists(hasText("Permiso necesario"), 5_000)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Permitir notificaciones"))
        compose.onNodeWithText("Permitir notificaciones").performClick()
        compose.onNodeWithText("Permiso necesario").assertExists()
        compose.runOnIdle { scheduler.nextStatus = ReminderStatus.Scheduled; permissionRevision.value++ }
        compose.waitUntilExactlyOneExists(hasText("Programado"), 5_000)
    }

    @Test
    fun first_backup_requires_plaintext_disclosure_before_document_picker() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        runBlocking { ledger.execute(LedgerCommand.Initialize(10_000)) }
        val preferences = FakePreferences()
        var creates = 0
        compose.setContent { PocketApp(ledger, preferences = preferences, onCreateBackup = { creates++ }) }

        compose.waitUntilExactlyOneExists(hasText("Ajustes"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithTag("settings_hub").performScrollToNode(hasText(SettingsSection.DATA.title))
        compose.onNodeWithText(SettingsSection.DATA.title).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasText("Crear backup completo"))
        compose.onNodeWithText("Crear backup completo").performClick()
        compose.onNodeWithText("Backup en texto claro").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, creates) }
        compose.onNodeWithText("Cancelar").performClick()
        compose.runOnIdle { assertEquals(0, creates) }
        compose.onNodeWithText("Crear backup completo").performClick()
        compose.onNodeWithText("Entendido, continuar").performClick()
        compose.waitUntil(5_000) { creates == 1 && preferences.current.plaintextBackupAcknowledged }
    }

    @Test
    fun onboarding_uses_the_selected_currency_for_funds_and_expense_defaults() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        val preferences = FakePreferences()
        compose.setContent { PocketApp(ledger, preferences = preferences) }

        compose.waitUntilExactlyOneExists(hasText("Configura tu primer periodo"), 5_000)
        compose.onNodeWithText("MXN").performClick()
        compose.onNodeWithTag("new_funds").performTextInput("1000.00")
        compose.onNodeWithText("Comenzar").performScrollTo().performClick()

        compose.waitUntilDoesNotExist(hasText("Configura tu primer periodo"), 10_000)
        compose.waitUntil(5_000) {
            preferences.current.defaultExpenseCurrency == com.aif31.pocket.domain.SupportedCurrency.MXN
        }
        val state = runBlocking { ledger.state.first { !it.needsOnboarding } }
        assertEquals(com.aif31.pocket.domain.SupportedCurrency.MXN, state.currentPeriod?.accountingCurrency)
        compose.waitUntilAtLeastOneExists(hasText("MXN 1,000.00"), 5_000)
    }

    @Test
    fun currency_settings_confirms_a_quoted_next_period_change_without_mutating_the_current_period() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        val preferences = FakePreferences().also {
            runBlocking { it.setOnlineFxEnabled(true) }
        }
        val exchangeRates = object : ExchangeRateRepository {
            override suspend fun quote(
                requestedDate: LocalDate,
                base: SupportedCurrency,
                quote: SupportedCurrency,
                forceRefresh: Boolean,
            ): FxQuote {
                assertEquals(LocalDate.of(2026, 2, 26), requestedDate)
                return FxQuote(requestedDate, requestedDate.minusDays(1), base, quote, "4.6", "TEST_FROZEN_QUOTE")
            }
        }
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000, accountingCurrency = SupportedCurrency.SAR)) }

        compose.setContent {
            PocketApp(
                ledger = ledger,
                preferences = preferences,
                exchangeRates = exchangeRates,
            )
        }

        compose.waitUntilExactlyOneExists(hasText("Ajustes"), 5_000)
        compose.onNodeWithText("Ajustes").performClick()
        compose.waitUntilExactlyOneExists(hasText("Moneda y conversión"), 5_000)
        compose.onNodeWithText("Moneda y conversión").performClick()
        compose.waitUntilAtLeastOneExists(hasText("El próximo periodo seguirá en SAR"), 5_000)
        compose.onNodeWithTag("next_period_currency_SAR").assertIsSelected()
        compose.onNodeWithText("Confirmar cambio próximo periodo").assertDoesNotExist()
        compose.onNodeWithTag("next_period_currency_USD").performClick()
        compose.waitUntilAtLeastOneExists(hasText("1 SAR = 4.6 USD"), 5_000)
        compose.onNodeWithTag("currency_settings_list")
            .performScrollToNode(hasText("Confirmar cambio próximo periodo"))
        compose.onNodeWithText("Confirmar cambio próximo periodo").performClick()
        assertNull(runBlocking { ledger.state.first().pendingCurrencyChange })
        compose.onNodeWithText("Cambiar a USD").performClick()

        compose.waitUntil(5_000) {
            runBlocking { ledger.state.first().pendingCurrencyChange?.boundary?.to == SupportedCurrency.USD }
        }
        val state = runBlocking { ledger.state.first() }
        assertEquals(SupportedCurrency.SAR, state.currentPeriod?.accountingCurrency)
        assertEquals("TEST_FROZEN_QUOTE", state.pendingCurrencyChange?.boundary?.source)
        assertEquals(LocalDate.of(2026, 2, 25), state.pendingCurrencyChange?.boundary?.quoteEffectiveDate)
        assertEquals(LocalDate.of(2026, 3, 25), state.pendingCurrencyChange?.boundary?.effectiveDate)
    }

    @Test
    fun expense_uses_the_preferred_input_currency_and_freezes_the_rendered_quote() {
        val zone = ZoneId.of("Asia/Riyadh")
        val ledger = RoomPocketLedger(database, Clock.fixed(Instant.parse("2026-02-26T09:00:00Z"), zone), zone)
        val preferences = FakePreferences().also {
            runBlocking {
                it.setOnlineFxEnabled(true)
                it.setDefaultExpenseCurrency(SupportedCurrency.USD)
            }
        }
        val exchangeRates = object : ExchangeRateRepository {
            override suspend fun quote(
                requestedDate: LocalDate,
                base: SupportedCurrency,
                quote: SupportedCurrency,
                forceRefresh: Boolean,
            ) = FxQuote(requestedDate, requestedDate.minusDays(1), base, quote, "3.75", "SAMA_PARITY")
        }
        runBlocking { ledger.execute(LedgerCommand.Initialize(100_000)) }
        var submitted: LedgerCommand.AddMovement? = null
        var submitResult: LedgerResult? = null
        val recordingLedger = object : PocketLedger by ledger {
            override suspend fun execute(command: LedgerCommand): LedgerResult {
                val result = ledger.execute(command)
                if (command is LedgerCommand.AddMovement) {
                    submitted = command
                    submitResult = result
                }
                return result
            }
        }

        compose.setContent {
            PocketApp(
                ledger = recordingLedger,
                preferences = preferences,
                exchangeRates = exchangeRates,
                openNewExpense = true,
            )
        }

        compose.waitUntilExactlyOneExists(hasTestTag("movement_amount"), 5_000)
        compose.onNodeWithTag("movement_currency_USD").assertIsSelected()
        compose.onNodeWithTag("movement_amount").performTextInput("10.00")
        compose.onNodeWithTag("movement_pocket_Supermercado")
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("movement_pocket_Supermercado").assertIsSelected()
        compose.waitUntilAtLeastOneExists(hasText("SAR 37.50"), 5_000)
        compose.onNodeWithText("Efectiva: 2026-02-25").assertIsDisplayed()
        compose.onNodeWithText("Fuente: SAMA_PARITY").assertIsDisplayed()
        compose.onNodeWithTag("movement_save").assertIsEnabled().performClick()

        compose.waitUntil(5_000) { submitted != null }
        assertEquals(LedgerResult.Success, submitResult)
        assertEquals(LocalDate.of(2026, 2, 25), submitted?.conversionEffectiveDate)
        compose.waitUntil(5_000) { runBlocking { ledger.state.first().movements.size == 1 } }
        val saved = runBlocking { ledger.state.first().movements.single() }
        assertEquals(1_000L, saved.originalAmountMinor)
        assertEquals("USD", saved.originalCurrencyCode)
        assertEquals(3_750L, saved.accountingAmountMinor)
        assertEquals("3.75", saved.rate)
        assertEquals(LocalDate.of(2026, 2, 25), saved.conversionEffectiveDate)
        assertEquals("SAMA_PARITY", saved.conversionSource)
    }

    /**
     * createComposeRule() runs composition coroutines on an UnconfinedTestDispatcher, so the state collector resumes
     * on Room's arch_disk_io transaction thread and applies snapshot changes there, racing the main thread's layout.
     * Production composes on AndroidUiDispatcher, which already resumes on main; this restores that for the test.
     */
    private fun PocketLedger.deliveringStateOnMain(): PocketLedger {
        val source = this
        return object : PocketLedger by source {
            override val state = source.state.onEach { withContext(Dispatchers.Main.immediate) {} }
        }
    }

    private class FakeReminderScheduler : ReminderScheduler {
        var enabled: Boolean? = null
        var time: LocalTime? = null
        var nextStatus: ReminderStatus = ReminderStatus.Scheduled
        override fun apply(enabled: Boolean, time: LocalTime) { this.enabled = enabled; this.time = time }
        override suspend fun status(enabled: Boolean) = if (enabled) nextStatus else ReminderStatus.Off
        override suspend fun applyAndCheck(enabled: Boolean, time: LocalTime): ReminderStatus {
            apply(enabled, time)
            return status(enabled)
        }
    }
}
