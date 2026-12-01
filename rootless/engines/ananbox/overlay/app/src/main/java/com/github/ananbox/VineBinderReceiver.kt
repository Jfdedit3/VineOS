package com.github.ananbox
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import java.util.UUID
class VineBinderReceiver: BroadcastReceiver() {
    companion object {
        @Volatile private var action: String?=null
        @Volatile private var remote: IBinder?=null
        fun newSession(): String {
            remote=null
            return ("com.github.ananbox.VINE."+UUID.randomUUID()).also { action=it }
        }
        fun closeSession() { action=null; remote=null }
    }
    override fun onReceive(context: Context,intent: Intent) {
        if(action==null||intent.action!=action) return
        val supplied=intent.extras?.getBinder("binder")
        if(supplied!=null&&remote==null&&supplied.pingBinder()) { remote=supplied; return }
        val local=intent.extras?.getBinder("local")?:return
        val target=remote?:return
        if(!target.pingBinder()||!local.pingBinder()) return
        val pending=goAsync()
        Thread {
            try { ILocalInterface.Stub.asInterface(local).onReceiveBinder(target) }
            catch(e: Exception) { android.util.Log.w("VineAnanbox","Guest Binder handshake failed",e) }
            finally { pending.finish() }
        }.start()
    }
}
