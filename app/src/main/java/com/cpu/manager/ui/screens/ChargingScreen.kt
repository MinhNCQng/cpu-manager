package com.cpu.manager.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.cpu.manager.R
import com.cpu.manager.domain.model.ChargingMonitorState
import com.cpu.manager.domain.model.ChargingSample
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

internal const val MAX_CHART_POINTS = 360

internal data class ChartStats(
    val minPower: Float,
    val maxPower: Float,
    val averagePower: Float,
    val durationMs: Long,
)

internal fun computeChartStats(samples: List<ChargingSample>): ChartStats? {
    if (samples.size < 2) return null
    var min = Float.MAX_VALUE
    var max = -Float.MAX_VALUE
    var sum = 0.0
    for (sample in samples) {
        if (sample.powerWatts < min) min = sample.powerWatts
        if (sample.powerWatts > max) max = sample.powerWatts
        sum += sample.powerWatts
    }
    return ChartStats(
        minPower = min,
        maxPower = max,
        averagePower = (sum / samples.size).toFloat(),
        durationMs = samples.last().timestampMs - samples.first().timestampMs,
    )
}

internal fun downsampleSamples(
    samples: List<ChargingSample>,
    maxPoints: Int = MAX_CHART_POINTS,
): List<ChargingSample> {
    if (samples.size <= maxPoints || maxPoints < 3) return samples
    val step = (samples.size - 1).toDouble() / (maxPoints - 1)
    val result = ArrayList<ChargingSample>(maxPoints)
    for (i in 0 until maxPoints) {
        val index = (i * step).roundToInt().coerceIn(0, samples.lastIndex)
        result.add(samples[index])
    }
    return result
}

@Composable
fun ChargingScreen(
    charging: ChargingMonitorState,
    onToggleMonitoring: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latest = charging.latestReading
    val samples = charging.samples
    val context = LocalContext.current
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    val notificationManager = remember { context.getSystemService(NotificationManager::class.java) }
    var batteryOptimizationIgnored by remember {
        mutableStateOf(powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: true)
    }
    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var liveUpdatesAllowed by remember {
        mutableStateOf(canPostPromotedNotifications(notificationManager))
    }
    var pendingStart by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsGranted = granted
        if (pendingStart) {
            pendingStart = false
            onToggleMonitoring(true)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryOptimizationIgnored =
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        notificationsGranted = hasNotificationPermission(context)
        liveUpdatesAllowed = canPostPromotedNotifications(notificationManager)
    }

    val chartStats = remember(samples) { computeChartStats(samples) }
    val placeholder = stringResource(R.string.value_placeholder)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.BatteryChargingFull,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.charging_power),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = latest?.status ?: placeholder,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (charging.isMonitoring) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = latest?.powerWatts?.let { formatWattsSigned(it) } ?: placeholder,
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricPill(
                        label = stringResource(R.string.voltage),
                        value = latest?.voltageVolts?.let {
                            String.format(Locale.US, "%.2f V", it)
                        } ?: placeholder,
                        modifier = Modifier.weight(1f),
                    )
                    MetricPill(
                        label = stringResource(R.string.current),
                        value = latest?.currentAmps?.let {
                            String.format(Locale.US, "%+.2f A", it)
                        } ?: placeholder,
                        modifier = Modifier.weight(1f),
                    )
                    MetricPill(
                        label = stringResource(R.string.battery),
                        value = latest?.batteryPercent?.let { "$it%" } ?: placeholder,
                        modifier = Modifier.weight(1f),
                    )
                }

                latest?.cellVoltagesVolts?.takeIf { it.size == 2 }?.let { cells ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.two_cells_format, cells[0], cells[1]),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(14.dp))

                Button(
                    onClick = {
                        when {
                            charging.isMonitoring -> onToggleMonitoring(false)
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !notificationsGranted -> {
                                pendingStart = true
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS,
                                )
                            }
                            else -> onToggleMonitoring(true)
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (charging.isMonitoring) R.string.stop_monitoring else R.string.start_monitoring,
                        ),
                    )
                }

                if (charging.isMonitoring) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.charging_sampling_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!notificationsGranted) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.notifications_blocked),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        Spacer(Modifier.height(6.dp))
                        FilledTonalButton(onClick = { openNotificationSettings(context) }) {
                            Text(stringResource(R.string.enable_notifications))
                        }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
                        !liveUpdatesAllowed
                    ) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.live_updates_disabled),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        Spacer(Modifier.height(6.dp))
                        FilledTonalButton(onClick = { openLiveUpdateSettings(context) }) {
                            Text(stringResource(R.string.enable_live_updates))
                        }
                    }
                }

                charging.error?.let { message ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (charging.isMonitoring && !batteryOptimizationIgnored) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.battery_optimization_on),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    Spacer(Modifier.height(6.dp))
                    FilledTonalButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                        .setData("package:${context.packageName}".toUri()),
                                )
                            }
                        },
                    ) {
                        Text(stringResource(R.string.disable_battery_optimization))
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.power_over_time),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))

                if (chartStats == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (charging.isMonitoring) {
                                    R.string.collecting_samples
                                } else {
                                    R.string.start_monitoring_hint
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    PowerChart(
                        samples = samples,
                        stats = chartStats,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MetricPill(
                            label = stringResource(R.string.peak),
                            value = formatWattsSigned(chartStats.maxPower),
                            modifier = Modifier.weight(1f),
                        )
                        MetricPill(
                            label = stringResource(R.string.average),
                            value = formatWattsSigned(chartStats.averagePower),
                            modifier = Modifier.weight(1f),
                        )
                        MetricPill(
                            label = stringResource(R.string.duration),
                            value = formatDuration(chartStats.durationMs),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

private data class ChartData(
    val bounds: AxisBounds,
    val points: List<ChargingSample>,
    val startMs: Long,
    val endMs: Long,
)

@Composable
private fun PowerChart(
    samples: List<ChargingSample>,
    stats: ChartStats,
    modifier: Modifier = Modifier,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val fillColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val textMeasurer = rememberTextMeasurer()
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val chartData = remember(samples, stats) {
        ChartData(
            bounds = niceAxis(stats.minPower, stats.maxPower),
            points = downsampleSamples(samples),
            startMs = samples.first().timestampMs,
            endMs = samples.last().timestampMs,
        )
    }

    Canvas(modifier = modifier) {
        val labelStyle = TextStyle(color = labelColor, fontSize = 10.sp)
        val leftPad = 48.dp.toPx()
        val rightPad = 8.dp.toPx()
        val topPad = 8.dp.toPx()
        val bottomPad = 20.dp.toPx()
        val chartWidth = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)

        val (axisMin, axisMax, step) = chartData.bounds
        val axisSpan = (axisMax - axisMin).coerceAtLeast(step)

        fun yOf(power: Float): Float =
            topPad + chartHeight * (1f - (power - axisMin) / axisSpan)

        val decimals = when {
            step >= 1f -> 0
            step >= 0.1f -> 1
            else -> 2
        }
        val labelFormat = "%.${decimals}f W"

        val intervals = ((axisMax - axisMin) / step).roundToInt().coerceAtLeast(1)
        for (i in 0..intervals) {
            val value = axisMin + step * i
            val y = yOf(value)
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(leftPad + chartWidth, y),
                strokeWidth = 1.dp.toPx(),
            )
            val layout = textMeasurer.measure(
                text = String.format(Locale.US, labelFormat, value),
                style = labelStyle,
            )
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    leftPad - layout.size.width - 6.dp.toPx(),
                    y - layout.size.height / 2f,
                ),
            )
        }

        if (axisMin < 0f) {
            val zeroY = yOf(0f)
            drawLine(
                color = gridColor,
                start = Offset(leftPad, zeroY),
                end = Offset(leftPad + chartWidth, zeroY),
                strokeWidth = 1.5.dp.toPx(),
            )
        }

        val t0 = chartData.startMs
        val t1 = chartData.endMs
        val timeSpan = (t1 - t0).coerceAtLeast(1L)

        val points = chartData.points.map { sample ->
            Offset(
                x = leftPad + chartWidth * ((sample.timestampMs - t0) / timeSpan.toFloat()),
                y = yOf(sample.powerWatts),
            )
        }

        val baselineY = topPad + chartHeight
        val fillPath = Path().apply {
            moveTo(points.first().x, baselineY)
            points.forEach { lineTo(it.x, it.y) }
            lineTo(points.last().x, baselineY)
            close()
        }
        drawPath(path = fillPath, color = fillColor)

        val linePath = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                lineTo(points[i].x, points[i].y)
            }
        }
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        drawCircle(color = lineColor, radius = 3.dp.toPx(), center = points.last())

        val startLabel = timeFormat.format(Date(t0))
        val endLabel = timeFormat.format(Date(t1))
        val startLayout = textMeasurer.measure(text = startLabel, style = labelStyle)
        val endLayout = textMeasurer.measure(text = endLabel, style = labelStyle)
        val timeY = size.height - bottomPad + 4.dp.toPx()
        drawText(textLayoutResult = startLayout, topLeft = Offset(leftPad, timeY))
        drawText(
            textLayoutResult = endLayout,
            topLeft = Offset(leftPad + chartWidth - endLayout.size.width, timeY),
        )
    }
}

private data class AxisBounds(
    val min: Float,
    val max: Float,
    val step: Float,
)

private fun niceAxis(minPower: Float, maxPower: Float): AxisBounds {
    val low = minOf(minPower, 0f)
    val high = maxOf(maxPower, 0f)
    val span = (high - low).coerceAtLeast(1f)
    val rawStep = span / 4f
    val magnitude = 10f.pow(floor(log10(rawStep)))
    val normalized = rawStep / magnitude
    val nice = when {
        normalized <= 1f -> 1f
        normalized <= 2f -> 2f
        normalized <= 5f -> 5f
        else -> 10f
    }
    val step = nice * magnitude
    val axisMin = floor(low / step) * step
    var axisMax = ceil(high / step) * step
    if (axisMax <= axisMin) axisMax = axisMin + step
    return AxisBounds(axisMin, axisMax, step)
}

private fun formatWattsSigned(watts: Float): String =
    String.format(Locale.US, "%+.1f W", watts)

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes > 0L) "${minutes}m ${seconds}s" else "${seconds}s"
}

private fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

private fun canPostPromotedNotifications(manager: NotificationManager?): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA ||
        manager?.canPostPromotedNotifications() != false

private fun openNotificationSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun openLiveUpdateSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
        openNotificationSettings(context)
        return
    }
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure { openNotificationSettings(context) }
}
