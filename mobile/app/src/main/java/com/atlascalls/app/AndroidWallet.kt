package com.atlascalls.app

import android.net.Uri
import androidx.activity.ComponentActivity
import com.solana.mobilewalletadapter.clientlib.ActivityResultSender
import com.solana.mobilewalletadapter.clientlib.ConnectionIdentity
import com.solana.mobilewalletadapter.clientlib.MobileWalletAdapter
import com.solana.mobilewalletadapter.clientlib.Solana as SolanaChain
import com.solana.mobilewalletadapter.clientlib.TransactionResult
import java.math.BigInteger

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
    private val adapter=MobileWalletAdapter(ConnectionIdentity(Uri.parse("https://atlascalls.xyz"),Uri.parse("favicon.ico"),"Atlas Calls"))
        .apply{blockchain=SolanaChain.Mainnet}
    private fun <T> TransactionResult<T>.checked():T=when(this){
        is TransactionResult.Success->payload
        is TransactionResult.NoWalletFound->error("No compatible Android wallet installed")
        is TransactionResult.Failure->error("Wallet request declined or unavailable")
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
    suspend fun disconnect(){try{adapter.disconnect(sender)}finally{adapter.authToken=null}}
}
