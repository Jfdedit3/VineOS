package com.github.ananbox
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import java.io.File
import java.io.IOException
import java.lang.reflect.Method

/** Do not relax hidden API policy or mutate ActivityManager. */
object LegacyBridge {
    private const val IFACE="android.app.IActivityManager"
    data class Schema(val code: Int,val method: Method)
    private val strings=Array<String>::class.java.name
    private fun supported(t: String)=t in setOf("android.app.IApplicationThread","android.content.IIntentReceiver",
        IBinder::class.java.name,Intent::class.java.name,Bundle::class.java.name,String::class.java.name,
        strings,"int","boolean","long","float","double","byte")
    fun schema(): Schema {
        val stub=Class.forName(IFACE+"\$Stub")
        val field=stub.getDeclaredField("TRANSACTION_broadcastIntent")
        field.isAccessible=true
        val code=field.getInt(null)
        val method=stub.methods.singleOrNull { it.name=="broadcastIntent" }
            ?:throw IOException("Host has no unique broadcastIntent schema")
        if(code<=0||method.parameterTypes.count { it==Intent::class.java }!=1||
            method.parameterTypes.any { !supported(it.name) }) throw IOException("Unsupported Binder schema")
        Parcel::class.java.getDeclaredField("mNativePtr").also { it.isAccessible=true }
        return Schema(code,method)
    }
    fun prepare(context: Context,guest: File,schema: Schema) {
        val action=VineBinderReceiver.newSession()
        for(key in listOf("local","binder")) {
            val intent=Intent(action).apply {
                component=ComponentName(context,VineBinderReceiver::class.java)
                putExtras(Bundle().apply { putBinder(key,Binder()) })
            }
            val p=Parcel.obtain()
            try {
                p.writeInterfaceToken(IFACE)
                for(type in schema.method.parameterTypes) when(type.name) {
                    Intent::class.java.name -> p.writeTypedObject(intent,0)
                    "android.app.IApplicationThread","android.content.IIntentReceiver",IBinder::class.java.name -> p.writeStrongBinder(null)
                    Bundle::class.java.name -> p.writeTypedObject(null as Bundle?,0)
                    String::class.java.name -> p.writeString(null)
                    strings -> p.writeStringArray(null)
                    "int" -> p.writeInt(0)
                    "boolean" -> p.writeBoolean(false)
                    "long" -> p.writeLong(0L)
                    "float" -> p.writeFloat(0f)
                    "double" -> p.writeDouble(0.0)
                    "byte" -> p.writeByte(0)
                    else -> throw IOException("Unknown host parameter")
                }
                if(!Anbox.dumpLegacyParcel(p,File(guest,key+"BroadcastIntent").path))
                    throw IOException("Native Parcel layout unsupported")
            } finally { p.recycle() }
        }
        File(guest,"trans_code").writeText(schema.code.toString())
    }
}
