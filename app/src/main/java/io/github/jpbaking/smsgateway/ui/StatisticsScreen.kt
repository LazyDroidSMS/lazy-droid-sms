package io.github.jpbaking.smsgateway.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.design.FittingText
import io.github.jpbaking.smsgateway.design.Legend
import io.github.jpbaking.smsgateway.design.Moment
import io.github.jpbaking.smsgateway.design.Muted
import io.github.jpbaking.smsgateway.design.NumberRow
import io.github.jpbaking.smsgateway.design.NumberStyle
import io.github.jpbaking.smsgateway.design.Page
import io.github.jpbaking.smsgateway.design.Part
import io.github.jpbaking.smsgateway.design.Range
import io.github.jpbaking.smsgateway.design.RankBar
import io.github.jpbaking.smsgateway.design.Section
import io.github.jpbaking.smsgateway.design.Segments
import io.github.jpbaking.smsgateway.design.SplitBar
import io.github.jpbaking.smsgateway.design.Symbol
import io.github.jpbaking.smsgateway.design.SymbolIcon
import io.github.jpbaking.smsgateway.design.TimeChart
import io.github.jpbaking.smsgateway.design.bytes
import io.github.jpbaking.smsgateway.design.count
import io.github.jpbaking.smsgateway.design.inset
import io.github.jpbaking.smsgateway.design.many
import io.github.jpbaking.smsgateway.design.palette
import io.github.jpbaking.smsgateway.design.percent
import io.github.jpbaking.smsgateway.design.symbolSize
import io.github.jpbaking.smsgateway.design.wholeWidth
import io.github.jpbaking.smsgateway.sms.SimInfo
import io.github.jpbaking.smsgateway.stats.DiskUsage
import io.github.jpbaking.smsgateway.stats.PhoneCapacity
import io.github.jpbaking.smsgateway.stats.Tally
import io.github.jpbaking.smsgateway.stats.TextColumn
import io.github.jpbaking.smsgateway.stats.TextStats
import io.github.jpbaking.smsgateway.stats.UsageColumn
import io.github.jpbaking.smsgateway.stats.UsageReading
import io.github.jpbaking.smsgateway.stats.usageColumns
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** When the columns of a chart start, at a moment in time. */
internal typealias Columns = (now: Long) -> List<Long>

/** One column, since midnight. */
internal val TODAY: Columns = { listOf(LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()) }

/** Moves on when a new hour or day begins while the screen is open. */
@Composable
private fun rememberStarts(columns: Columns): List<Long> {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(30_000)
            }
        }
    }
    return remember(columns, now) { columns(now) }
}

/** Counts again whenever a message changes. Null until the first time. */
@Composable
internal fun rememberTextStats(app: GatewayApp, columns: Columns): TextStats? {
    val starts = rememberStarts(columns)
    val stats by remember(starts) {
        app.db.messages().observeFacts(starts.first()).map { TextStats.of(it, starts) }.flowOn(Dispatchers.Default)
    }.collectAsState(initial = null)
    return stats
}

@Composable
private fun rememberUsageColumns(app: GatewayApp, columns: Columns): List<UsageColumn> {
    val starts = rememberStarts(columns)
    val usage by remember(starts) {
        app.db.usage().observeSince(starts.first()).map { usageColumns(it, starts) }.flowOn(Dispatchers.Default)
    }.collectAsState(initial = emptyList())
    return usage
}

@Composable
internal fun StatisticsScreen(app: GatewayApp) {
    var range by rememberSaveable { mutableStateOf(Range.WEEK) }
    val columns = remember(range) { { now: Long -> range.starts(now) } }
    val stats = rememberTextStats(app, columns)
    val usage = rememberUsageColumns(app, columns)
    val usageNow = rememberUsageNow(app)
    val sims = remember { app.sims.activeSims() }
    val total = stats?.let { (it.received + it.outgoing).toLong() }

    Page(
        header = { TabHeader(Tab.STATISTICS, total?.let { "${many(it, "text")} in the last ${range.title}" }) },
        columns = true,
    ) {
        Box(Modifier.wholeWidth()) { Segments(Range.entries.map { it to it.title }, range) { range = it } }
        // The columns can still be those of the range before, for a moment.
        if (stats != null && stats.columns.size == range.columns) {
            TextsCard(stats, range)
            ArrivedCard(stats)
            KeysCard(stats)
            SimCards(sims, stats, "in ${range.title}")
            FailuresCard(stats)
        }
        // Together, and only once there are numbers: a card keeps its side of an unfolded phone, and this
        // one grows a lot when they come.
        if (usageNow != null) {
            UsageCard(usageNow, app.usageMeter.cores)
            if (usage.size == range.columns) UsageOverTime(usage, range)
        }
        Retention(app.settings.messageRetentionDays, range)
    }
}

private enum class Metric(val title: String, val symbol: Symbol) {
    SENT("Sent", Symbol.SENT), RECEIVED("Received", Symbol.RECEIVED), FAILED("Failed", Symbol.FAILED), PARTS("SMS parts sent", Symbol.PAGE);

    fun of(stats: TextStats) = when (this) {
        SENT -> stats.sent
        RECEIVED -> stats.received
        FAILED -> stats.failed
        PARTS -> stats.parts
    }

    fun of(column: TextColumn) = when (this) {
        SENT -> column.sent
        RECEIVED -> column.received
        FAILED -> column.failed
        PARTS -> column.parts
    }
}

/** Each number is also the button that shows it in the chart. */
@Composable
private fun TextsCard(stats: TextStats, range: Range) = Section("Texts", Symbol.STATISTICS) {
    var metric by rememberSaveable { mutableStateOf(Metric.SENT) }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (pair in Metric.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in pair) MetricTile(one, count(one.of(stats).toLong()), one == metric, Modifier.weight(1f)) { metric = one }
        }
    }
    val color = when (metric) {
        Metric.SENT -> palette.sent
        Metric.RECEIVED -> palette.received
        Metric.FAILED -> MaterialTheme.colorScheme.error
        Metric.PARTS -> palette.rest
    }
    TimeChart(
        metric.title,
        stats.columns.map { Moment(range.nameOf(it.start, long = true), range.nameOf(it.start, long = false), metric.of(it).toDouble()) },
        whole = true, color = color,
    ) { count(it.toLong()) }
}

@Composable
private fun MetricTile(metric: Metric, number: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SymbolIcon(metric.symbol, Modifier.symbolSize(22.dp), tint = if (selected) scheme.onPrimaryContainer else scheme.primary)
            Column {
                Text(number, style = NumberStyle, maxLines = 1)
                FittingText(metric.title, 13.sp)
            }
        }
    }
}

@Composable
private fun ArrivedCard(stats: TextStats) {
    if (stats.outgoing == 0) return
    val error = MaterialTheme.colorScheme.error
    val noReport = stats.sent - stats.delivered
    Section("Did they arrive?", Symbol.SEND, many(stats.outgoing.toLong(), "text")) {
        SplitBar(
            listOf(
                Part(palette.good, stats.delivered.toDouble()), Part(palette.rest, noReport.toDouble()),
                Part(error, stats.failed.toDouble()),
            ),
            whole = stats.outgoing.toDouble(),
        )
        Outcome("Delivered", Symbol.GOOD, palette.good, stats.delivered)
        Outcome("Sent, no report", Symbol.TICK, MaterialTheme.colorScheme.onSurfaceVariant, noReport)
        Outcome("Failed", Symbol.FAILED, error, stats.failed)
        if (stats.onTheWay > 0) Outcome("On the way", Symbol.TIME, MaterialTheme.colorScheme.onSurfaceVariant, stats.onTheWay)
        if (noReport > 0) Muted("Not every carrier says when a text has arrived.")
    }
}

@Composable
private fun Outcome(name: String, symbol: Symbol, color: Color, number: Int) = Row(
    Modifier.semantics(mergeDescendants = true) { },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = color)
    Text(name, Modifier.weight(1f))
    Text(count(number.toLong()), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
}

@Composable
private fun KeysCard(stats: TextStats) {
    if (stats.byKey.isEmpty()) return
    Section("Sent by", Symbol.KEY, "API key") {
        val most = stats.byKey.first().count
        for (key in stats.byKey.take(MOST_KEYS)) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            NumberRow(key.name ?: "Unknown", count(key.count.toLong()), null)
            RankBar(key.count.toDouble() / most, palette.sent)
        }
        val others = stats.byKey.drop(MOST_KEYS)
        if (others.isNotEmpty()) NumberRow(many(others.size.toLong(), "other key"), count(others.sumOf(Tally::count).toLong()), null)
    }
}

private const val MOST_KEYS = 8

@Composable
private fun FailuresCard(stats: TextStats) {
    if (stats.failures.isEmpty()) return
    Section("Why texts failed", Symbol.WARNING, tint = palette.warn) {
        for (failure in stats.failures) NumberRow(failure.name ?: "Unknown", count(failure.count.toLong()), null)
    }
}

/** Each SIM with what went through it. [stats] can also know a SIM that isn't in the phone any more. */
@Composable
internal fun SimCards(sims: List<SimInfo>, stats: TextStats?, period: String) = Section("SIM cards", Symbol.SIM) {
    val gone = stats?.bySim.orEmpty().filter { used -> sims.none { it.slot == used.slot } }
    if (sims.isEmpty()) Text("No active SIMs found (or phone permission not granted).")
    sims.forEachIndexed { i, sim ->
        if (i > 0) HorizontalDivider()
        SimRow(
            "${sim.slot + 1}",
            sim.carrierName ?: sim.displayName ?: "SIM ${sim.slot + 1}",
            listOfNotNull(sim.number, if (sim.isDefaultSms) "used by default" else null, "simSlot ${sim.slot}", "subscriptionId ${sim.subscriptionId}").joinToString(", "),
            stats, sim.slot, period,
        )
    }
    for (used in gone) {
        HorizontalDivider()
        SimRow(
            if (used.slot >= 0) "${used.slot + 1}" else "?",
            if (used.slot >= 0) "SIM ${used.slot + 1}" else "Unknown SIM",
            if (used.slot >= 0) "Not in the phone right now" else "Android didn't say which one", stats, used.slot, period,
        )
    }
    if (stats != null && stats.received + stats.sent > 0) Legend(palette.received to "Received", palette.sent to "Sent")
}

@Composable
private fun SimRow(number: String, name: String, detail: String, stats: TextStats?, slot: Int, period: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // One corner is cut more than the others, like that of a SIM card.
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(9.dp, 16.dp, 9.dp, 9.dp)).background(palette.tile),
                Alignment.Center,
            ) { Text(number, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Muted(detail)
            }
        }
        if (stats != null) {
            val used = stats.bySim.firstOrNull { it.slot == slot }
            val received = used?.received ?: 0
            val sent = used?.sent ?: 0
            if (received + sent > 0) SplitBar(listOf(Part(palette.received, received.toDouble()), Part(palette.sent, sent.toDouble())))
            Muted("${count(received.toLong())} received, ${count(sent.toLong())} sent $period")
        }
    }
}

/** What LazyDroidSMS itself needs at the moment. [cpuPercent] is null until there are two readings to compare. */
private class UsageNow(val cpuPercent: Double?, val reading: UsageReading, val disk: DiskUsage?, val phone: PhoneCapacity)

/** Measured again every few seconds, only while it's on the screen. */
@Composable
private fun rememberUsageNow(app: GatewayApp): UsageNow? {
    var usage by remember { mutableStateOf<UsageNow?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withContext(Dispatchers.IO) {
                val meter = app.usageMeter
                // Drawing the screen for the first time takes a lot, and says nothing about the gateway.
                delay(700)
                var before = meter.read()
                var disk = meter.disk()
                usage = UsageNow(usage?.cpuPercent, before, disk, meter.phone())
                var round = 0
                while (true) {
                    delay(if (round == 0) 1_500 else 4_000)
                    val now = meter.read()
                    // Storage changes slowly, and asking for it takes longer.
                    if (++round % 8 == 0) disk = meter.disk()
                    usage = UsageNow(now.cpuPercentSince(before, meter.cores), now, disk, meter.phone())
                    before = now
                }
            }
        }
    }
    return usage
}

/** The short form, on Status. */
@Composable
internal fun UsageTiles(app: GatewayApp, open: () -> Unit) = Section("What the app needs", Symbol.PHONE, "Right now", onClick = open) {
    val usage = rememberUsageNow(app)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberTile(usage?.cpuPercent?.let(::percent) ?: NOTHING, "processor", Symbol.PROCESSOR, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
        NumberTile(usage?.reading?.memory?.let(::bytes) ?: NOTHING, "memory", Symbol.MEMORY, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
        NumberTile(usage?.disk?.total?.let(::bytes) ?: NOTHING, "storage", Symbol.STORAGE, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
    }
}

private const val NOTHING = "\u2013"

/** A number that stands alone, with what it counts below. */
@Composable
internal fun NumberTile(number: String, name: String, symbol: Symbol, tint: Color, modifier: Modifier) = Column(
    modifier.inset().padding(horizontal = 12.dp, vertical = 10.dp).semantics(mergeDescendants = true) { },
    verticalArrangement = Arrangement.spacedBy(2.dp),
) {
    SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = tint)
    FittingText(number, 19.sp, NumberStyle)
    FittingText(name, 13.sp)
}

@Composable
private fun UsageCard(usage: UsageNow, cores: Int) = Section("What the app needs", Symbol.PHONE, "Right now") {
    val phone = usage.phone
    Need(Symbol.PROCESSOR, "Processor", usage.cpuPercent?.let(::percent) ?: "Measuring\u2026", null)
    SplitBar(listOf(Part(MaterialTheme.colorScheme.primary, usage.cpuPercent ?: 0.0)), whole = 100.0)
    Muted("Of all $cores cores. Showing this screen is part of it.")
    Need(
        Symbol.MEMORY, "Memory", "${bytes(usage.reading.memory)} of ${bytes(phone.memory)}",
        if (usage.reading.tunnelMemory > 0) "${bytes(usage.reading.tunnelMemory)} of it for the Cloudflare Tunnel" else null,
    )
    Shares(usage.reading.memory, phone.memory, phone.freeMemory)
    usage.disk?.let { disk ->
        Need(
            Symbol.STORAGE, "Storage", "${bytes(disk.total)} of ${bytes(phone.disk)}",
            "${bytes(disk.app)} the app, ${bytes(disk.data)} its data. The messages and everything else in the database: ${bytes(disk.database)}",
        )
        Shares(disk.total, phone.disk, phone.freeDisk)
    }
    Legend(MaterialTheme.colorScheme.primary to "LazyDroidSMS", palette.rest to "Everything else", palette.track to "Free")
}

@Composable
private fun Need(symbol: Symbol, name: String, number: String, detail: String?) = Column(Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, Modifier.weight(1f))
        Text(number, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
    if (detail != null) Muted(detail)
}

@Composable
private fun Shares(app: Long, whole: Long, free: Long) = SplitBar(
    listOf(
        Part(MaterialTheme.colorScheme.primary, app.toDouble()),
        Part(palette.rest, (whole - free - app).coerceAtLeast(0).toDouble()),
    ),
    whole.toDouble(),
)

private enum class Resource(val title: String) { PROCESSOR("Processor"), MEMORY("Memory"), STORAGE("Storage") }

@Composable
private fun UsageOverTime(usage: List<UsageColumn>, range: Range) = Section("What it needed over time", Symbol.TIME) {
    var resource by rememberSaveable { mutableStateOf(Resource.PROCESSOR) }
    if (usage.all { it.cpuPercent == null }) {
        Muted("Nothing yet. While the server runs, this is measured every 5 minutes.")
        return@Section
    }
    Segments(Resource.entries.map { it to it.title }, resource, inset = true) { resource = it }
    TimeChart(
        resource.title,
        usage.map {
            val value = when (resource) {
                Resource.PROCESSOR -> it.cpuPercent
                Resource.MEMORY -> it.memory
                Resource.STORAGE -> it.disk
            }
            Moment(range.nameOf(it.start, long = true), range.nameOf(it.start, long = false), value)
        },
        whole = false, color = MaterialTheme.colorScheme.primary, line = true,
    ) { if (resource == Resource.PROCESSOR) percent(it) else bytes(it.toLong()) }
    Muted("On average. Measured every 5 minutes while the server runs.")
}

@Composable
private fun Retention(days: Int, range: Range) {
    val covered = range == Range.DAY || days == 0 || days >= range.columns
    Muted(
        "Counted from the messages on this phone" + if (covered) {
            "."
        } else {
            ", which are only kept for ${many(days.toLong(), "day")}. Change that under Settings \u2192 Storage."
        },
        Modifier.wholeWidth(),
    )
}
