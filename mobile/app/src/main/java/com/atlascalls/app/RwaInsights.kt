package com.atlascalls.app

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun freshGap(entry:JSONObject,ref:JSONObject?):Boolean{
    if(ref==null||ref.optBoolean("stale")||!entry.optDouble("gap").isFinite())return false
    if(ref.text("unit")=="share"&&ref.text("session")!="Regular session")return false
    val now=System.currentTimeMillis()
    val spot=readTime(entry.text("updated"))
    val base=ref.optLong("at")
    return now-spot in -60000L until 1200000L&&now-base in -60000L until 1200000L&&kotlin.math.abs(spot-base)<=1200000L
}

@Composable
internal fun RwaSpread(app: Atlas, id: String, entry: JSONObject, ref: JSONObject?, rules: List<JSONObject>, token: String, changed: () -> Unit) {
    val saved = rules.firstOrNull { it.getString("token") == token }
    val gap = entry.optDouble("gap")
    if (!gap.isFinite() && saved == null) return
    var dialog by remember(id, token) { mutableStateOf(false) }
    var threshold by remember(id, token) { mutableStateOf(saved?.getString("threshold") ?: "2") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val ctx = app.activity
    val available=freshGap(entry,ref)
    val muted=preferences(ctx).mode("rwa")=="Off"
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun save(active: Boolean) {
        val value = threshold.replace(',', '.').toDoubleOrNull()
        if (active && (value == null || !value.isFinite() || value <= 0 || value > 1000)) {
            error = "Enter a percentage up to 1,000"
            return
        }
        busy = true
        scope.launch {
            try {
                val body = JSONObject().put("id", id).put("token", token).put("enabled", active)
                if (active) body.put("threshold", value)
                app.api("/rwa/alert", body)
                if (active) {
                    scheduleAtlasChecks(ctx)
                    refreshInbox(ctx)
                    if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                dialog = false
                changed()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Alert unavailable" }
            finally { busy = false }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (gap.isFinite() && ref != null) {
                val stale = !available
                Text(pct(gap) + " nominal gap", color = if (stale) Coral else Ink)
                Caption((if (stale) "Paused · " else "") + "vs 1 " + ref.getString("symbol") + " " + ref.getString("unit"))
            } else Caption("Spread unavailable")
        }
        TextButton(onClick = { dialog = true },enabled=saved!=null||available) {
            Text(if (saved != null) "±" + saved.getString("threshold") + "%" else "Alert")
        }
    }
    if (dialog) AlertDialog(
        onDismissRequest = { if (!busy) dialog = false },
        title = { Text("Nominal gap alert") },
        text = {
            Column {
                OutlinedTextField(threshold, { threshold = it.take(10); error = "" }, singleLine = true,
                    label = { Text("Absolute gap · %") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if(!available)Caption("Waiting for fresh prices during the reference market session")
                if(muted)TextButton({dialog=false;app.tab("alerts");app.alertPage=2}){Text("Alerts off · Settings")}
                if (error.isNotBlank()) Text(error, color = Coral)
            }
        },
        confirmButton = { TextButton(onClick = { save(true) }, enabled = !busy && available && !muted) { Text("Save") } },
        dismissButton = {
            Row {
                if (saved != null) TextButton(onClick = { save(false) }, enabled = !busy) { Text("Remove", color = Coral) }
                TextButton(onClick = { dialog = false }, enabled = !busy) { Text("Cancel") }
            }
        }
    )
}

@Composable
internal fun RwaHistory(app: Atlas, id: String, kind: String) {
    Load("/rwa/history?id=" + enc(id), app) { report ->
        val rows = report.optJSONArray("correlations")?.objects().orEmpty()
        val actions = report.optJSONArray("actions")?.objects().orEmpty()
        var expanded by remember(id) { mutableStateOf(false) }
        AtlasCard {
            Caption("Tokenized return correlations · 90D")
            if (rows.isEmpty()) Caption("Insufficient matching history")
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.getString("name"), color = Ink)
                    Caption(row.getInt("count").toString() + " pairs")
                    Text("%+.2f".format(row.getDouble("r")), color = Mint)
                }
            }
            if (kind in listOf("stock", "etf")) {
                HorizontalDivider(color = Line)
                Caption("Underlying share · Yahoo Finance · 1Y")
                when {
                    report.isNull("actions") -> Caption("Corporate actions unavailable")
                    actions.isEmpty() -> Caption("No reported actions")
                    else -> {
                        Text("Dividends  " + report.dailyMoney("dividends") + " / share", color = Ink)
                        actions.take(if (expanded) actions.size else 3).forEach { action ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Caption(action.getString("date"))
                                Text(action.getString("kind"), color = Ink)
                                Text(if (action.has("ratio")) action.getString("ratio") else action.dailyMoney("amount"), color = Ink)
                            }
                        }
                        if (actions.size > 3) TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "All actions") }
                    }
                }
            }
        }
    }
}
