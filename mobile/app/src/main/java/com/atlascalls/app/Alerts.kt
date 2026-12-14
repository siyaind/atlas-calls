package com.atlascalls.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

private const val channelId = "atlas_price_rules"
private const val workName = "atlas_price_checks"

fun scheduleAtlasChecks(context: Context) {
    val manager = WorkManager.getInstance(context)
    val work = PeriodicWorkRequestBuilder<PriceAlertWorker>(15, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    manager.enqueueUniquePeriodicWork(workName, ExistingPeriodicWorkPolicy.KEEP, work)
}

private fun canNotify(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() && manager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
}

private fun JSONObject.ruleLabel(): String {
    val asset = Asset.from(getJSONObject("asset"))
    val comparator = if (optString("direction") == "above") "≥" else "≤"
    return "${asset.symbol.uppercase()} $comparator $${decimalLabel(optDouble("target"))}"
}

private fun localTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

@SuppressLint("MissingPermission")
@Synchronized
private fun markEvents(context: Context, events: List<JSONObject>, foreground: Boolean) {
    val store = context.getSharedPreferences(workName, Context.MODE_PRIVATE)
    val seen = store.getStringSet("seen", emptySet()).orEmpty()
    val manager = context.getSystemService(NotificationManager::class.java)
    if (!foreground && canNotify(context)) {
        manager.createNotificationChannel(NotificationChannel(channelId, "Price alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val launch = Intent(context, MainActivity::class.java).putExtra("route", "alerts")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val target = PendingIntent.getActivity(context, 30, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        events.asReversed().filter { it.getString("id") !in seen }.forEach { event ->
            val notification = Notification.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if(event.has("title"))event.getString("title") else event.ruleLabel())
                .setContentText(if(event.has("body"))event.getString("body") else "${event.dailyMoney("price")} · Data by Coingecko API")
                .setContentIntent(target)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setWhen(event.getLong("at"))
                .build()
            manager.notify(event.getString("id"), 1, notification)
        }
    }
    store.edit().putStringSet("seen", (seen.toList()+events.map { it.getString("id") }).distinct().takeLast(500).toSet()).apply()
}

class PriceAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            val report = request("/alerts/evaluate", JSONObject())
            markEvents(applicationContext, report.getJSONArray("events").objects(), false)
            val notices = request("/notices", JSONObject()).getJSONArray("events").objects()
            markEvents(applicationContext, notices, false)
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { if (runAttemptCount < 2) Result.retry() else Result.success() }
    }
}

@Composable
fun AlertsScreen(app: Atlas) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf(emptyList<JSONObject>()) }
    var otherEvents by remember { mutableStateOf(emptyList<JSONObject>()) }
    var events by remember { mutableStateOf(emptyList<JSONObject>()) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(canNotify(context)) }
    var editing by remember { mutableStateOf(false) }
    var id by remember { mutableStateOf("") }
    var asset by remember { mutableStateOf(app.asset) }
    var threshold by remember { mutableStateOf("") }
    var above by remember { mutableStateOf(true) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        enabled = granted && canNotify(context)
    }
    val preferences = remember(context) { context.getSharedPreferences(workName, Context.MODE_PRIVATE) }
    fun prompt() {
        if (Build.VERSION.SDK_INT >= 33 && !preferences.getBoolean("requested", false)) {
            preferences.edit().putBoolean("requested", true).apply()
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    LifecycleResumeEffect(Unit) {
        enabled = canNotify(context)
        onPauseOrDispose { }
    }
    fun render(report: JSONObject) {
        rules = report.getJSONArray("rules").objects()
        events = report.getJSONArray("events").objects()
        if (rules.any { it.optBoolean("active") }) scheduleAtlasChecks(context)
        markEvents(context, events, true)
        status = if (report.optInt("unavailable") > 0) "Some prices unavailable" else ""
    }
    LaunchedEffect(revision,app.wallet.address) {
        try {
            otherEvents = app.api("/notices", JSONObject()).getJSONArray("events").objects()
            markEvents(context, otherEvents,true)
        } catch(e:CancellationException){throw e}catch(_:Exception){}
    }
    LaunchedEffect(revision) {
        busy = true
        try { render(app.api("/alerts/evaluate", JSONObject())) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            try { render(app.api("/alerts")) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            status = "Price check unavailable"
        } finally { busy = false }
    }
    fun update(body: JSONObject) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val creating = editing
                render(app.api("/alerts", body))
                deleting = null
                editing = false
                if (creating) {
                    if (!enabled && Build.VERSION.SDK_INT >= 33 && !preferences.getBoolean("requested", false)) prompt()
                    revision++
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Rule unavailable") }
            finally { busy = false }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !busy, onClick = { id=""; asset=app.asset; above=true; threshold=""; editing=true }) { Text("New alert") }
                TextButton(enabled = !busy, onClick = { revision++ }) { Text("Check now") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
            if (status.isNotEmpty()) Text(status, color = Coral)
            if (rules.isNotEmpty()) {
                if (!enabled) TextButton(onClick = { prompt() }) { Text("Enable notifications") }
                Caption("Background checks · ~15 min or longer")
            }
        }
        if (rules.isEmpty() && !busy && status.isEmpty()) item { Caption("No price alerts") }
        items(rules, key = { it.getString("id") }) { rule ->
            AtlasCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).clickable { app.go("asset", Asset.from(rule.getJSONObject("asset"))) }) {
                        Text(rule.ruleLabel(), fontWeight = FontWeight.SemiBold, color = Ink)
                        val stamp = rule.optLong("checked")
                        Caption(if (stamp > 0) "${rule.dailyMoney("last")} · ${localTime(stamp)}" else "Pending")
                    }
                    Switch(checked = rule.optBoolean("active"), enabled = !busy, onCheckedChange = {
                        update(JSONObject().put("id", rule.getString("id")).put("active", it))
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val state = when {
                        !rule.optBoolean("active") -> "Paused"
                        rule.optBoolean("inside") -> "Reached"
                        else -> "Watching"
                    }
                    Caption(state)
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = {
                        id = rule.getString("id")
                        asset = Asset.from(rule.getJSONObject("asset"))
                        above = rule.optString("direction") == "above"
                        threshold = decimalLabel(rule.getDouble("target"))
                        editing = true
                    }) { Text("Edit") }
                    TextButton(enabled = !busy, onClick = { deleting = rule }) { Text("Delete", color = Coral) }
                }
            }
        }
        items(otherEvents) { entry ->
            AtlasCard {
                Text(entry.getString("title"),fontWeight=FontWeight.SemiBold)
                Text(entry.getString("body"))
                Caption(localTime(entry.getLong("at")))
            }
        }
        if (events.isNotEmpty()) item { Heading("Recent triggers") }
        items(events, key = { it.getString("id") }) { event ->
            Column(Modifier.fillMaxWidth().clickable { app.go("asset", Asset.from(event.getJSONObject("asset"))) }) {
                Text(event.ruleLabel(), color = Ink, fontWeight = FontWeight.SemiBold)
                Caption("${event.dailyMoney("price")}  ·  ${localTime(event.getLong("at"))}")
            }
            HorizontalDivider(color = Line)
        }
    }
    if (editing) AlertDialog(
        onDismissRequest = { if (!busy) editing = false }, title = { Text(if (id.isBlank()) "Price alert" else "Edit alert") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (id.isBlank()) DailyAssetPicker(app, asset) { asset = it }
                else Text(asset.name)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(above, onClick = { above = true }, label = { Text("At or above") })
                    FilterChip(!above, onClick = { above = false }, label = { Text("At or below") })
                }
                OutlinedTextField(threshold, onValueChange = { threshold = it.replace(',', '.').take(48) }, singleLine = true,
                    label = { Text("Target · USD") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = {
            val target = threshold.toDoubleOrNull()
            TextButton(enabled = !busy && target != null && target > 0 && target < 1e30, onClick = {
                update(JSONObject().put("id", id).put("asset", asset.json()).put("target", target)
                    .put("direction", if (above) "above" else "below"))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { editing = false }) { Text("Cancel") } }
    )
    deleting?.let { rule ->
        AlertDialog(onDismissRequest = { if (!busy) deleting = null }, title = { Text("Delete alert?") },
            text = { Text(rule.ruleLabel()) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                update(JSONObject().put("id", rule.getString("id")).put("remove", true))
            }) { Text("Delete", color = Coral) } },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleting = null }) { Text("Cancel") } })
    }
}
