package com.atlascalls.app

import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.solanamobile.seekerconnect.DappIdentity
import com.solanamobile.seekerconnect.MemoryAuthorizationCache
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectConfig
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject

/** In-memory wallet authorization and server session. A cold start requires a new signature. */
class Wallet(private val activity: ComponentActivity) {
    private val androidWallet=AndroidWallet(activity)
    private var useAndroid=false
    internal val usesAndroid get()=useAndroid
    internal var chooser by mutableStateOf<CompletableDeferred<Boolean?>?>(null)
        private set
    val dialogs = SeekerConnectDialogState()
    private val client = SeekerConnect(
        SeekerConnectConfig(
            identity = DappIdentity("Atlas Calls", "https://atlascalls.xyz", "favicon.ico"),
            chain = "solana:mainnet"
        ),
        MwaSeekerLink(activity.application),
        MemoryAuthorizationCache(),
        dialogs
    )
    var address by mutableStateOf("")
        private set
    var session by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    private var generation = 0

    private suspend fun <T> exclusive(block: suspend () -> T): T {
        check(!busy) { "Wallet request in progress" }
        busy = true
        return try { block() } finally { busy = false }
    }

    private suspend fun signChallenge(pubkey: String, challenge: JSONObject, purpose: String): JSONObject {
        val message = challenge.getString("message")
        val id = challenge.getString("id")
        require(message.startsWith("Atlas Calls • $purpose\n") &&
            message.contains("\nWallet $pubkey\n") && message.contains("\nNonce $id\n")) {
            "Unexpected signing request"
        }
        val bytes = message.encodeToByteArray()
        val result = if(useAndroid)androidWallet.message(pubkey,bytes)
            else client.signMessages(activity, listOf(pubkey), listOf(bytes)).single()
        // MWA can return the signed payload (message followed by one Ed25519 signature)
        // or just the signature. Do not accept a wallet-rewritten challenge.
        check(result.size == 64 || (result.size == bytes.size + 64 &&
            result.copyOfRange(0, bytes.size).contentEquals(bytes))) { "Wallet changed the message" }
        val signature = result.copyOfRange(result.size - 64, result.size)
        return JSONObject().put("id", id).put("signature", Base64.encodeToString(signature, Base64.NO_WRAP))
    }

    suspend fun connect() = exclusive {
        val active = generation
        val choice=CompletableDeferred<Boolean?>()
        chooser=choice
        val selected=try{choice.await()}finally{chooser=null}
        if(selected==null)return@exclusive
        useAndroid=selected
        activity.withWalletHandoff(useAndroid) {
            val pubkey=if(useAndroid)androidWallet.connect() else client.connect(activity).accounts.first().address
            val challenge = request("/auth/challenge", JSONObject().put("wallet", pubkey))
            check(active == generation) { "Wallet disconnected" }
            val signed = signChallenge(pubkey, challenge, "Sign in on this device")
            val result = request("/auth/verify", signed)
            check(active == generation && result.getString("wallet") == pubkey) { "Wallet changed" }
            clearPortfolioCache(activity)
            session = result.getString("token")
            address = pubkey
        }
    }

    suspend fun signCall(challenge: JSONObject): JSONObject = exclusive {
        check(address.isNotBlank() && session.isNotBlank()) { "Wallet disconnected" }
        val active = generation
        val signed = activity.withWalletHandoff(useAndroid){signChallenge(address, challenge, "Paper decision")}
        check(active == generation) { "Wallet disconnected" }
        signed
    }

    /** Sign only. Broadcasting remains an explicit action of the reviewed swap flow. */
    suspend fun signTransaction(base64: String): String = exclusive {
        check(address.isNotBlank() && session.isNotBlank()) { "Wallet disconnected" }
        val active = generation
        val tx = Base64.decode(base64, Base64.DEFAULT)
        val signatures = tx.first().toInt()
        val messageStart = 1 + signatures * 64
        require(signatures in 1..127 && messageStart < tx.size) { "Invalid transaction" }
        val signed = if(useAndroid)activity.withWalletHandoff(true){androidWallet.transaction(address,tx)}
            else client.signTransactions(activity, listOf(tx)).single()
        check(active == generation && signed.size == tx.size && signed.first() == tx.first() &&
            signed.copyOfRange(messageStart, signed.size).contentEquals(tx.copyOfRange(messageStart, tx.size))) {
            "Transaction changed during signing"
        }
        Base64.encodeToString(signed, Base64.NO_WRAP)
    }

    suspend fun sendThroughWallet(owner:String,tx:ByteArray,expires:Long,beforeSend:suspend ()->Unit):ByteArray=exclusive {
        val active=generation
        check(useAndroid&&session.isNotBlank()&&owner==address){"Reconnect wallet"}
        activity.withWalletHandoff(true){
            androidWallet.send(owner,tx,expires){
                check(active==generation&&owner==address){"Wallet changed"}
                beforeSend()
                check(active==generation&&owner==address){"Wallet changed"}
                check(System.currentTimeMillis()<expires){"Quote expired"}
            }
        }
    }

    fun expire(){clearPortfolioCache(activity);generation++;address="";session=""}
    fun disconnect() {
        clearPortfolioCache(activity)
        generation++
        chooser?.complete(null)
        val wasAndroid=useAndroid
        val previous = session
        address = ""
        session = ""
        activity.lifecycleScope.launch {
            runCatching { if(wasAndroid)activity.withWalletHandoff(true){androidWallet.disconnect()} else client.disconnect() }
            if (previous.isNotBlank()) runCatching { request("/auth/logout", JSONObject(), previous) }
        }
    }
}
