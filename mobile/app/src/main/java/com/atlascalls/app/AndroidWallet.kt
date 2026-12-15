package com.atlascalls.app

import android.net.Uri
import androidx.activity.ComponentActivity
import com.solana.mobilewalletadapter.clientlib.ActivityResultSender
import com.solana.mobilewalletadapter.clientlib.ConnectionIdentity
import com.solana.mobilewalletadapter.clientlib.MobileWalletAdapter
import com.solana.mobilewalletadapter.clientlib.Solana as SolanaChain
import com.solana.mobilewalletadapter.clientlib.TransactionResult
import java.math.BigInteger
import com.solana.mobilewalletadapter.clientlib.TransactionParams
import com.solana.mobilewalletadapter.clientlib.protocol.JsonRpc20Client
import com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient

internal fun walletFailure(message:String,code:Int?=null):String=when {
    message=="Wallet changed" -> "Wallet account changed · Reconnect the selected account"
    message=="Quote expired" -> "Quote expired · Refresh quotes"
    message=="Auth token invalid" -> "Wallet session expired · Disconnect and reconnect"
    message=="User did not authorize signing" -> "Wallet returned no signature · Check wallet activity"
    message=="Transaction payloads invalid" -> "Wallet rejected the transaction · Refresh quotes"
    message=="Not all transactions were submitted" -> "Wallet could not confirm submission · Check activity"
    code == -32601 -> "Wallet does not support this request"
    message.contains("Timed out",true) -> "Wallet timed out · Check wallet activity"
    message.contains("cancel",true)||message.contains("interrupted",true) -> "Wallet request interrupted · Check wallet activity"
    message.contains("association",true)||message.startsWith("IO error") -> "Wallet connection lost · Check wallet activity"
    code!=null -> "Wallet error (RPC $code) · Check wallet activity"
    else -> "Wallet response unavailable · Check wallet activity"
}

internal fun walletSends(android:Boolean,privateRelay:Boolean,plan:Boolean)=android&&!privateRelay&&!plan

internal fun walletAddress(bytes:ByteArray):String{
    require(bytes.size==32)
    val digits="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    val base=BigInteger.valueOf(58)
    var n=BigInteger(1,bytes)
    val out=StringBuilder()
    while(n.signum()>0){
        val (q,r)=n.divideAndRemainder(base)
        out.append(digits[r.toInt()])
        n=q
    }
    return "1".repeat(bytes.takeWhile{it==0.toByte()}.size)+out.reverse()
}

internal class AndroidWallet(activity:ComponentActivity) {
    private val sender=ActivityResultSender(activity)
    private val adapter=MobileWalletAdapter(ConnectionIdentity(Uri.parse("https://atlascalls.xyz"),Uri.parse("favicon.ico"),"Atlas Calls"),timeout=60_000)
        .apply{blockchain=SolanaChain.Mainnet}
    private fun <T> TransactionResult<T>.checked():T=when(this){
        is TransactionResult.Success->payload
        is TransactionResult.NoWalletFound->error("No compatible Android wallet installed")
        is TransactionResult.Failure->error(walletFailure(message,(e as? JsonRpc20Client.JsonRpc20RemoteException)?.code))
    }
    suspend fun connect():String{
        adapter.authToken=null
        return adapter.transact(sender){auth->walletAddress(auth.accounts.first().publicKey)}.checked()
    }
    suspend fun message(address:String,bytes:ByteArray):ByteArray=adapter.transact(sender){auth->
        val key=auth.accounts.first().publicKey
        require(walletAddress(key)==address){"Wallet changed"}
        val signed=signMessagesDetached(arrayOf(bytes),arrayOf(key)).messages.single()
        require(signed.message.contentEquals(bytes)&&signed.addresses.single().contentEquals(key)){"Unexpected signed message"}
        signed.signatures.single()
    }.checked()
    suspend fun transaction(address:String,tx:ByteArray):ByteArray=adapter.transact(sender){auth->
        require(walletAddress(auth.accounts.first().publicKey)==address){"Wallet changed"}
        signTransactions(arrayOf(tx)).signedPayloads.single()
    }.checked()
    // One wallet prompt, no server submission. Capture the ID inside the adapter
    // callback so a failure closing the local association cannot lose it.
    suspend fun send(address:String,tx:ByteArray,expires:Long,beforeSend:suspend ()->Unit):ByteArray {
        var returned:ByteArray?=null
        val response=adapter.transact(sender){auth->
            require(walletAddress(auth.accounts.first().publicKey)==address){"Wallet changed"}
            check(System.currentTimeMillis()<expires){"Quote expired"}
            beforeSend()
            val params=TransactionParams(null,"confirmed",false,0,null)
            signAndSendTransactions(arrayOf(tx),params).signatures.single().also{returned=it}
        }
        val partial=((response as? TransactionResult.Failure<*>)?.e as? MobileWalletAdapterClient.NotSubmittedException)
            ?.signatures?.singleOrNull()
        return returned ?: partial ?: response.checked()
    }
    suspend fun disconnect(){try{adapter.disconnect(sender)}finally{adapter.authToken=null}}
}
