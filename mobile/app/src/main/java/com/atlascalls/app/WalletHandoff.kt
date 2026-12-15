package com.atlascalls.app

import android.app.*
import android.content.*
import android.os.*

// Android 14+ may freeze a cached dApp while the wallet is still waiting for
// approval. Keep only the local adapter session alive for the user request.
class WalletHandoff:Service(){
    private val handler=Handler(Looper.getMainLooper())
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val key="wallet_session"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(key,"Wallet connection",NotificationManager.IMPORTANCE_LOW))
        val note=Notification.Builder(this,key).setContentTitle("Wallet request in progress")
            .setSmallIcon(android.R.drawable.ic_lock_lock).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try{
            startForeground(726,note)
            handler.postDelayed({stopSelf(startId)},120000)
        }catch(_:RuntimeException){stopSelf(startId)}
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int){stopSelf(startId)}
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy()}
}
internal suspend fun <T> Context.withWalletHandoff(active:Boolean,block:suspend ()->T):T{
    if(!active||Build.VERSION.SDK_INT<34)return block()
    val intent=Intent(this,WalletHandoff::class.java)
    val started=runCatching{startForegroundService(intent)!=null}.getOrDefault(false)
    return try{block()}finally{if(started)stopService(intent)}
}
