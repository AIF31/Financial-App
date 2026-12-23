package com.aif31.pocket.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.aif31.pocket.R
import com.aif31.pocket.data.ComparisonMode
import com.aif31.pocket.data.LedgerState
import com.aif31.pocket.data.SpendPaceStatus
import com.aif31.pocket.data.PocketBudgetStatus
import com.aif31.pocket.data.budgetStatusAt
import com.aif31.pocket.data.PeriodComparison
import com.aif31.pocket.data.PeriodInsights
import com.aif31.pocket.data.PeriodRecap
import com.aif31.pocket.data.RecurringCharges
import com.aif31.pocket.data.PocketPeriodSummary
import com.aif31.pocket.domain.SupportedCurrency

@Composable
internal fun ActionableDashboardContent(
    state: LedgerState,
    contentPadding: PaddingValues,
    onManagePockets: () -> Unit,
    modifier: Modifier = Modifier,
    onRecordExpenseIn: (pocketId: String) -> Unit = {},
    onComparePeriods: () -> Unit = {},
    onOpenAnalysis: (periodId: String) -> Unit = {},
    recapDismissedPeriodId: String? = null,
    onDismissRecap: (periodId: String) -> Unit = {},
) {
    val period = state.currentPeriod
    val insights = remember(state) { period?.let { PeriodInsights.of(state, it.id) } }
    val recap = remember(state) { PeriodRecap.forCurrentPeriod(state) }
    // Hidden at once on tap, before the stored preference catches up.
    var recapClosedHere by rememberSaveable { mutableStateOf<String?>(null) }
    val shownRecap = recap?.takeIf {
        state.elapsedDays <= RECAP_DAYS && it.insights.period.id != recapDismissedPeriodId && it.insights.period.id != recapClosedHere
    }
    val activePockets = remember(state.pockets, insights) {
        state.pockets
            .filterNot { it.pocket.archived || it.retiredThisPeriod }
            .sortedBy { summary -> summary.budgetStatusAt(insights).ordinal }
    }
    val accountingCurrency = period?.accountingCurrency ?: SupportedCurrency.SAR
    fun money(minor: Long): String = MoneyText.format(minor, accountingCurrency)
    val comparison = remember(state) {
        period?.let { current ->
            PeriodComparison.previousPeriodId(state, current.id)?.let { PeriodComparison.of(state, current.id, it) }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("dashboard_list"),
        contentPadding = contentPadding.plusMargin(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "period-header", contentType = "period-header") {
            Row(
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                    Text("Tu periodo", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = null)
                            Text(
                                period?.let { formatPeriodRange(it.start, it.endExclusive) } ?: "Sin periodo activo",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                    if (period?.isTransition == true) {
                        Text(
                            "Periodo de transición",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Image(
                    painter = painterResource(R.drawable.pocket_logo),
                    contentDescription = null,
                    modifier = Modifier.size(56.dp).clip(CircleShape),
                )
            }
        }
        if (period?.needsReview == true) {
            item(key = "period-review", contentType = "period-review") {
                Card(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Revisa el presupuesto de este periodo", style = MaterialTheme.typography.titleMedium)
                        Text("Se crearon periodos pendientes mientras la app estaba cerrada. Confirma que los importes siguen siendo correctos.")
                        Button(onClick = onManagePockets) { Text("Revisar Pockets") }
                    }
                }
            }
        }
        item(key = "availability", contentType = "availability") {
            AvailabilityHero(
                state = state,
                insights = insights,
                comparison = comparison,
                accountingCurrency = accountingCurrency,
                onComparePeriods = onComparePeriods,
                onOpenAnalysis = onOpenAnalysis,
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
            )
        }
        item(key = "metrics", contentType = "metrics") {
            CompactMetrics(
                metrics = listOf("Sin asignar" to money(state.unallocatedMinor), "Gastado" to money(state.netSpendMinor)),
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
            )
        }
        // Below the hero, so the available amount stays the first figure on screen.
        shownRecap?.let { recap ->
            item(key = "recap", contentType = "recap") {
                PeriodRecapCard(
                    recap = recap,
                    onOpenAnalysis = { onOpenAnalysis(recap.insights.period.id) },
                    onDismiss = {
                        recapClosedHere = recap.insights.period.id
                        onDismissRecap(recap.insights.period.id)
                    },
                    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                )
            }
        }
        if (insights != null) {
            item(key = "analysis-entry", contentType = "analysis-entry") {
                AnalysisEntry(onClick = { onOpenAnalysis(insights.period.id) }, modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp))
            }
        }
        item(key = "pockets-header", contentType = "pockets-header") {
            // The whole header opens Pockets. A separate "Ver todos" button at the row's end would sit in the
            // floating action button's column, where it can scroll into place almost entirely covered.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "Ver todos los Pockets", role = Role.Button, onClick = onManagePockets),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Tus Pockets",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Text("Ver todos", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (activePockets.isEmpty()) {
            item(key = "empty-pockets", contentType = "empty-pockets") {
                Surface(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Aún no hay Pockets activos", style = MaterialTheme.typography.titleMedium)
                        Text("Crea un Pocket para asignar presupuesto y seguir su disponibilidad.")
                        TextButton(onClick = onManagePockets) { Text("Crear Pocket") }
                    }
                }
            }
        } else {
            items(activePockets, key = { it.pocket.id }, contentType = { "pocket-row" }) { summary ->
                PocketProgressRow(
                    summary = summary,
                    accountingCurrency = accountingCurrency,
                    status = summary.budgetStatusAt(insights),
                    runOut = insights?.runOutDateByPocket?.get(summary.pocket.id)?.let { runOutText(it, state.currentLocalDate) },
                    onRecordExpense = { onRecordExpenseIn(summary.pocket.id) },
                    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).animateItem(),
                )
            }
        }
    }
}

@Composable
private fun AvailabilityHero(
    state: LedgerState,
    insights: PeriodInsights?,
    comparison: PeriodComparison?,
    accountingCurrency: SupportedCurrency,
    onComparePeriods: () -> Unit,
    onOpenAnalysis: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var detailsExpanded by rememberSaveable { mutableStateOf(false) }
    fun money(minor: Long) = MoneyText.format(minor, accountingCurrency)
    val paceStatus = insights?.paceStatus ?: SpendPaceStatus.ON_PLAN
    val status = when (paceStatus) {
        SpendPaceStatus.NO_FUNDS -> "Asigna fondos para orientar el periodo"
        SpendPaceStatus.OVERSPENT -> "Gastaste más de lo asignado a tus Pockets"
        SpendPaceStatus.OVER_PACE -> "Tu ritmo supera los fondos del periodo"
        SpendPaceStatus.EARLY_OVER_PACE -> "Vas por encima del plan, pero aún es pronto para saberlo"
        SpendPaceStatus.ON_PLAN -> "Vas dentro del plan"
    }
    val needsAttention = paceStatus == SpendPaceStatus.OVERSPENT || paceStatus == SpendPaceStatus.OVER_PACE
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.primary,
        contentColor = onPrimary,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Disponible", style = MaterialTheme.typography.titleMedium)
                Text(money(state.trackedAvailabilityMinor), style = MaterialTheme.typography.displaySmall)
                Text(daysLeftText(insights?.remainingDays ?: (state.totalDays - state.elapsedDays).coerceAtLeast(0)), style = MaterialTheme.typography.titleMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        when {
                            needsAttention -> Icons.Default.Warning
                            paceStatus == SpendPaceStatus.EARLY_OVER_PACE -> Icons.Default.Info
                            else -> Icons.Default.CheckCircle
                        },
                        contentDescription = null,
                    )
                    Text(status, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (insights != null) {
                HorizontalDivider(color = onPrimary.copy(alpha = 0.24f))
                DisclosureRow(
                    expanded = detailsExpanded,
                    onExpandedChange = { detailsExpanded = it },
                    label = if (detailsExpanded) "Ocultar detalles" else "Ver detalles",
                    color = onPrimary,
                    modifier = Modifier.semantics {
                        contentDescription = if (detailsExpanded) "Ocultar métricas del periodo" else "Mostrar métricas del periodo"
                    },
                )
                AnimatedVisibility(
                    visible = detailsExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    HeroDetails(state, insights, comparison, onComparePeriods, onOpenAnalysis)
                }
            }
        }
    }
}

@Composable
private fun HeroDetails(
    state: LedgerState,
    insights: PeriodInsights,
    comparison: PeriodComparison?,
    onComparePeriods: () -> Unit,
    onOpenAnalysis: (String) -> Unit,
) {
    val currency = insights.accountingCurrency
    fun money(minor: Long) = MoneyText.format(minor, currency)
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val muted = onPrimary.copy(alpha = 0.8f)
    val recurring = remember(state, insights.period.id) { RecurringCharges.of(state, insights.period.id) }
    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Ritmo de gasto", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        SpendPaceMetrics(
            insights = insights,
            color = onPrimary,
            supportingColor = muted,
            barColor = onPrimary,
            trackColor = onPrimary.copy(alpha = 0.2f),
            afterProjectionContent = {
                val recurringTotal = recurring.totalExpectedMinor
                if (recurring.items.isNotEmpty() && recurringTotal != null) {
                    Text(
                        "Cargos recurrentes pendientes: ${money(recurringTotal)} (${recurring.items.size})",
                        color = onPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = "Ver análisis del periodo", role = Role.Button) { onOpenAnalysis(insights.period.id) }
                            .padding(vertical = 8.dp),
                    )
                }
            },
        )
        Spacer(Modifier.height(4.dp))
        Text("Frente al periodo anterior", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        val baseline = comparison?.convertedBaseline
        when {
            comparison == null -> Text("Aún no existe un periodo anterior", color = muted)
            // No frozen rate links the currencies: the previous pace stays in its own currency, with no difference.
            baseline == null -> MetricRow(
                label = "Promedio diario del periodo anterior",
                value = comparison.baseline.averageDailySpendMinor
                    ?.let { MoneyText.format(it, comparison.baseline.accountingCurrency) } ?: "—",
                supporting = "Usa otra moneda sin un tipo congelado; no se calcula la diferencia.",
                color = onPrimary,
                supportingColor = muted,
            )
            else -> MetricRow(
                label = "Promedio diario del periodo anterior",
                value = baseline.averageDailySpendMinor?.let(::money) ?: "—",
                supporting = baseline.averageDailyDeltaMinor?.let { spendDeltaText(it, baseline.averageDailyDeltaPercent, currency) },
                color = onPrimary,
                supportingColor = onPrimary,
            )
        }
        // The ledger's own previous-period figure: total spend, or daily pace for a transition period (already shown above).
        if (state.comparisonMode == ComparisonMode.TOTAL_SPEND) {
            state.previousPeriodComparisonMinor?.let { previousTotal ->
                MetricRow(
                    label = "Gasto total del periodo anterior",
                    value = money(previousTotal),
                    supporting = "Llevas ${money(insights.netSpendMinor)} en este periodo",
                    color = onPrimary,
                    supportingColor = muted,
                )
            }
        }
        Button(
            onClick = onComparePeriods,
            colors = ButtonDefaults.buttonColors(containerColor = onPrimary, contentColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            Icon(Icons.Default.Insights, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("Comparar periodos")
        }
    }
}

/**
 * Metric tiles side by side. When an amount such as "SAR 4,200.00" cannot fit on one line in a half-width tile, as
 * with large fonts, the tiles stack at full width so the currency and the number stay together.
 */
@Composable
private fun CompactMetrics(metrics: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val valueStyle = MaterialTheme.typography.titleMedium
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val spacing = 12.dp
        val sideBySideTextWidth = with(LocalDensity.current) {
            ((maxWidth - spacing * (metrics.size - 1)) / metrics.size - COMPACT_METRIC_PADDING * 2).roundToPx()
        }
        val widestValue = metrics.maxOf { (_, value) -> measurer.measure(value, valueStyle, softWrap = false).size.width }
        if (widestValue > sideBySideTextWidth) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
                metrics.forEach { (label, value) -> CompactMetric(label, value, valueStyle, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                metrics.forEach { (label, value) -> CompactMetric(label, value, valueStyle, Modifier.weight(1f)) }
            }
        }
    }
}

private val COMPACT_METRIC_PADDING = 16.dp

@Composable
private fun CompactMetric(label: String, value: String, valueStyle: TextStyle, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            Modifier.padding(COMPACT_METRIC_PADDING).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = valueStyle)
        }
    }
}

/** The recap shows during the first week of a new period, until it is closed. */
private const val RECAP_DAYS = 7

/** How the previous period closed: spending against plan, overspent and best Pockets, top merchant, and rollover. */
@Composable
private fun PeriodRecapCard(recap: PeriodRecap, onOpenAnalysis: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val insights = recap.insights
    fun money(minor: Long) = MoneyText.format(minor, insights.accountingCurrency)
    val onContainer = MaterialTheme.colorScheme.onSecondaryContainer
    Card(
        modifier = modifier.testTag("period_recap"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = onContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
                Text("Así cerró tu periodo anterior", style = MaterialTheme.typography.titleMedium)
                Text(formatPeriodRange(insights.period.start, insights.period.endExclusive), style = MaterialTheme.typography.bodySmall)
            }
            Text(
                buildString {
                    append("Gastaste ${money(insights.netSpendMinor)}")
                    if (insights.availableBudgetMinor > 0) {
                        append(" de ${money(insights.availableBudgetMinor)}")
                        insights.budgetUsedPercent?.let { append(" ($it%)") }
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            RecapLine(
                icon = if (recap.overspentPockets.isEmpty()) Icons.Default.CheckCircle else Icons.Default.Warning,
                text = if (recap.overspentPockets.isEmpty()) {
                    "Ningún Pocket se pasó de su presupuesto"
                } else {
                    "Te pasaste en " + recap.overspentPockets.joinToString(", ") {
                        "${it.pocket.name} (${money(-it.availabilityMinor)})"
                    }
                },
            )
            recap.bestPocket?.let { RecapLine(Icons.Default.Savings, "Mejor control: ${it.pocket.name}, usaste el ${it.consumedPercent}%") }
            recap.topMerchant?.let { RecapLine(Icons.Default.Storefront, "Donde más gastaste: ${it.name}, ${money(it.netSpendMinor)}") }
            if (recap.rolloverCarriedMinor > 0) {
                RecapLine(
                    Icons.AutoMirrored.Filled.Redo,
                    "Pasaron ${MoneyText.format(recap.rolloverCarriedMinor, recap.carriedCurrency)} a este periodo como rollover",
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("dismiss_recap")) { Text("Cerrar", color = onContainer) }
                Button(onClick = onOpenAnalysis, modifier = Modifier.testTag("recap_analysis")) { Text("Ver análisis") }
            }
        }
    }
}

@Composable
private fun RecapLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Opens the period's breakdowns: merchants, weekdays, payment methods, foreign currency, rollover, and trend. */
@Composable
private fun AnalysisEntry(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).testTag("open_analysis"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.BarChart, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Análisis del periodo", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Comercios, días, métodos de pago, moneda extranjera y tendencia",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PocketProgressRow(
    summary: PocketPeriodSummary,
    accountingCurrency: SupportedCurrency,
    status: PocketBudgetStatus,
    runOut: String?,
    onRecordExpense: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = status.presentation()
    val available = availableText(summary.availabilityMinor, accountingCurrency)
    fun rollover(amount: String) = "Rollover: $amount"
    fun consumption(budget: String) = "${summary.consumedPercent}% consumido · Presupuesto $budget"
    // The card's label already says all of this; exposing the pieces too would make screen readers repeat it.
    val coveredByLabel = Modifier.semantics { hideFromAccessibility() }
    // The whole card records a spend in this Pocket. A separate small button at the row's end would sit in the
    // floating action button's column, where a partly covered target is too small to use reliably.
    Card(
        modifier = modifier
            .clip(CardDefaults.shape)
            .clickable(onClickLabel = "Registrar gasto en ${summary.pocket.name}", onClick = onRecordExpense)
            // A card scrolled partly out of view exposes only its visible children, so it carries its own label.
            .semantics { contentDescription = listOfNotNull(summary.pocket.name, available.text, rollover(MoneyText.format(summary.rolloverMinor, accountingCurrency)), runOut, consumption(MoneyText.format(summary.budgetMinor, accountingCurrency)), colors.label).joinToString(". ") }
            .testTag("pocket_row_${summary.pocket.name}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PocketArtworkPlate(summary.pocket.iconKey, plateSize = 52.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(summary.pocket.name, style = MaterialTheme.typography.titleMedium, modifier = coveredByLabel)
                    Text(
                        available,
                        color = if (summary.availabilityMinor < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        modifier = coveredByLabel,
                    )
                    Text(
                        rollover(MoneyText.unbroken(summary.rolloverMinor, accountingCurrency)),
                        modifier = coveredByLabel.testTag("rollover_${summary.pocket.name}"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    runOut?.let {
                        Row(
                            modifier = coveredByLabel.testTag("run_out_${summary.pocket.name}"),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(8.dp))
                }
            }
            LinearProgressIndicator(
                progress = { (summary.consumedPercent / 100f).coerceIn(0f, 1f) },
                modifier = coveredByLabel.fillMaxWidth().height(6.dp),
                color = colors.indicator,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                drawStopIndicator = {},
            )
            val consumed = @Composable { textModifier: Modifier ->
                Text(
                    consumption(MoneyText.unbroken(summary.budgetMinor, accountingCurrency)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = coveredByLabel.then(textModifier),
                )
            }
            // Beside the badge, large text would be squeezed until it split words and amounts.
            if (LocalDensity.current.fontScale > LARGE_FONT_SCALE) {
                consumed(Modifier)
                PocketStatusBadge(status, coveredByLabel)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    consumed(Modifier.weight(1f))
                    PocketStatusBadge(status, coveredByLabel)
                }
            }
        }
    }
}
