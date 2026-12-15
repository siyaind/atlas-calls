package com.atlascalls.app

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun String.shortWallet() = take(5) + "…" + takeLast(4)
private fun JSONObject.scoreLabel(): String {
    val rate = optDouble("accuracy")
    return if (!rate.isFinite()) "—" else String.format(Locale.US, "%.1f%%", rate)
}

@Composable
private fun Stat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Caption(label)
        Text(value, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
    }
}

@Composable
private fun MyRecord(data: JSONObject) {
    AtlasCard {
        Caption("Personal record  ·  All durations")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("Accuracy", data.scoreLabel())
            Stat("Correct", "${data.getInt("wins")} / ${data.getInt("scored")}")
            Stat("Pending", data.getInt("pending").toString())
        }
        HorizontalDivider(color = Line)
        for (key in listOf("follow", "pass")) {
            val sub = data.getJSONObject(key)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (key == "follow") "Follow" else "Pass", color = Ink)
                Caption("${sub.getInt("scored")} scored   ·   ${sub.scoreLabel()}")
            }
        }
        if (data.getInt("tied") + data.getInt("unavailable") > 0)
            Caption("${data.getInt("tied")} tied  ·  ${data.getInt("unavailable")} unpriced")
    }
}

@Composable
internal fun SignedRecord(call: JSONObject) {
    var expanded by remember(call.getString("id")) { mutableStateOf(false) }
    AtlasCard(onClick = { expanded = !expanded }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(call.getString("wallet").shortWallet(), color = Mint, fontWeight = FontWeight.SemiBold)
            val result = when {
                call.getString("status") != "resolved" -> call.getString("status")
                call.isNull("correct") -> "Tie"
                call.getBoolean("correct") -> "Correct"
                else -> "Miss"
            }
            Text(result, color = when(result) {"Correct" -> Mint; "Miss" -> Coral; else -> Muted})
        }
        Text(call.getString("symbol") + " · " + forecastLabel(call.getString("decision"), call.getString("benchmark")), color = Ink, fontWeight = FontWeight.Bold)
        val whenMade = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(call.getLong("createdAt")))
        val edge = call.optDouble("edgePct")
        Caption(whenMade + "   ·   " + call.optInt("hours",1) + "h vs " + call.getString("benchmark") +
            if (edge.isFinite()) String.format(Locale.US,"   ·   %+.2f pp",edge) else "")
        Caption(call.getString("market"))
        if (expanded) {
            HorizontalDivider(color = Line)
            Caption(call.getString("message"))
            Caption("Ed25519  ·  " + call.getString("signature"))
        }
    }
}

@Composable
fun CommunityScreen(app: Atlas) {
    var privateSpace by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !privateSpace, onClick = { privateSpace=false }, label = { Text("Public") })
            FilterChip(selected = privateSpace, onClick = { privateSpace=true }, label = { Text("My circles") })
        }
        Box(Modifier.weight(1f)) {
            if (privateSpace) PrivateCircles(app) else PublicCallers(app)
        }
    }
}

@Composable
private fun PrivateCircles(app: Atlas) {
    val scope = rememberCoroutineScope()
    val account = app.wallet.address
    var error by remember(account) { mutableStateOf("") }
    var busy by remember(account) { mutableStateOf(false) }
    if (account.isBlank()) {
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Heading("Private circles")
            Action("Connect wallet", !busy) {
                busy = true
                scope.launch {
                    try { app.wallet.connect() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "Wallet connection cancelled" }
                    finally { busy = false }
                }
            }
            if (error.isNotBlank()) Caption(error)
        }
        return
    }

    key(account) {
        var content by remember { mutableStateOf<JSONObject?>(null) }
        var dialog by remember { mutableStateOf("") }
        var input by remember { mutableStateOf("") }
        val group = content?.optJSONObject("group")
        val current = group?.getString("id").orEmpty()
        fun load(id: String = current, action: String = "", value: String = "") {
            if (busy) return
            busy = true
            error = ""
            scope.launch {
                try {
                    var chosen = id
                    if (action.isNotEmpty()) {
                        val body = JSONObject().put("group", id)
                        when(action) {
                            "create" -> body.put("name", value)
                            "join" -> body.put("code", value)
                            "sharing" -> body.put("enabled",value.toBoolean())
                        }
                        val result = app.api("/community/$action", body)
                        chosen = result.getString("group")
                        if (action == "invite") {
                            input = result.getString("code")
                            dialog = "invite"
                            return@launch
                        }
                    }
                    content = app.api("/community?group=" + enc(chosen))
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    error = e.message ?: "Circle unavailable"
                    if (action.isEmpty()) content = null
                } finally { busy = false }
            }
        }
        LaunchedEffect(account) { load("") }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Heading("My record")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { load() }, enabled = !busy) { Text("Refresh") }
                }
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (error.isNotEmpty()) item { Text(error,color = Coral) }
            content?.let { data ->
                item { MyRecord(data.getJSONObject("personal")) }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Heading("Circles")
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { input="";dialog="create" }, enabled = !busy) { Text("Create") }
                        TextButton(onClick = { input="";dialog="join" }, enabled = !busy) { Text("Join") }
                    }
                }
                val groups = data.getJSONArray("groups").objects()
                if (groups.isEmpty()) item { Caption("No private circles") }
                else item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        groups.forEach {
                            val id = it.getString("id")
                            FilterChip(selected = current == id, enabled = !busy,
                                onClick = { load(id) }, label = { Text(it.getString("name")) })
                        }
                    }
                }
            }
            if (group != null) {
                val members = group.getJSONArray("members").objects()
                val owner = group.getBoolean("owner")
                item {
                    AtlasCard {
                        Heading(group.getString("name"))
                        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                            Text("Share new calls",color = Ink,modifier = Modifier.weight(1f))
                            Switch(checked=group.getBoolean("sharing"),enabled = !busy,
                                onCheckedChange={ load(action="sharing",value=it.toString()) })
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                            if (owner) TextButton(enabled = !busy, onClick = { load(action="invite") }) { Text("New invite") }
                            TextButton(enabled = !busy, onClick = { dialog="leave" }) {
                                Text(if(owner) "Delete circle" else "Leave circle",color=Coral)
                            }
                        }
                    }
                }
                item { Heading("Circle records") }
                items(members, key = { it.getString("wallet") }) { member ->
                    val address = member.getString("wallet")
                    AtlasCard {
                        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if(address==account) "You" else address.shortWallet(),color = Ink)
                            Text(member.scoreLabel(),color=Mint,fontWeight=FontWeight.Bold)
                        }
                        Caption("All calls · ${member.getInt("wins")}/${member.getInt("scored")} correct  ·  ${member.getInt("pending")} pending  ·  ${member.getInt("count")} shared")
                    }
                }
                val calls = group.getJSONArray("calls").objects()
                item { Heading("Verified calls") }
                if (calls.isEmpty()) item { Caption("No shared calls") }
                items(calls, key = { it.getString("id") }) { SignedRecord(it) }
            }
        }

        if (dialog.isNotEmpty()) {
            val leaving = dialog=="leave"
            val invite = dialog=="invite"
            val owner = group?.optBoolean("owner")==true
            val title = when(dialog) {
                "create" -> "Create circle"
                "join" -> "Join circle"
                "invite" -> "One use · 24 hours"
                else -> if (owner) "Delete circle for everyone?" else "Leave circle?"
            }
            AlertDialog(onDismissRequest={dialog=""},title={Text(title)},
                text={
                    if (!leaving) OutlinedTextField(input, { input=it.take(36) }, readOnly=invite, singleLine=true,
                        label={Text(if(dialog=="create")"Circle name" else "Invitation code")})
                },
                dismissButton={TextButton(onClick={dialog=""}) {Text("Cancel")}},
                confirmButton={
                    TextButton(enabled=leaving||input.isNotBlank(),onClick={
                        if (invite) {
                            val clipboard = app.activity.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Circle invitation",input))
                        } else load(action=dialog, value=input.trim())
                        dialog=""
                    }) { Text(when { invite -> "Copy"; leaving && owner -> "Delete"; leaving -> "Leave"; else -> "Confirm" }) }
                })
        }
    }
}
