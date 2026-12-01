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

/** Do not relax hidden API policy or mutate ActivityManager. */
object LegacyBridge {
    private const val IFACE="android.app.IActivityManager"
    private val strings=Array<String>::class.java.name
    internal fun schema(report: (String) -> Unit): BroadcastSchemaResolver.Schema {
        report("Android API " + android.os.Build.VERSION.SDK_INT + ", target API metadata lookup")
        val iface=Class.forName(IFACE)
        val stub=Class.forName(IFACE+"\$Stub")
        val schema=BroadcastSchemaResolver.resolve(stub,iface,report)
            ?:throw IOException("Android hides or changes the legacy Ananbox Binder interface. No compatible transaction metadata is accessible.")
        // Check before downloading the ROM, without changing Android's hidden API policy.
        runCatching { Parcel::class.java.getDeclaredField("mNativePtr").also { it.isAccessible=true } }
            .getOrElse { throw IOException("Host Parcel native layout is inaccessible; legacy Binder bridge cannot run",it) }
        report("Binder variant: "+schema.method.name+"; code="+schema.code+"; source="+schema.source)
        return schema
    }
    internal fun prepare(context: Context,guest: File,schema: BroadcastSchemaResolver.Schema) {
        val action=VineBinderReceiver.newSession()
        for(key in listOf("local","binder")) {
            val intent=Intent(action).apply {
                component=ComponentName(context,VineBinderReceiver::class.java)
                putExtras(Bundle().apply { putBinder(key,Binder()) })
            }
            val p=Parcel.obtain()
            try {
                p.writeInterfaceToken(IFACE)
                for((index,type) in schema.method.parameterTypes.withIndex()) when(type.name) {
                    Intent::class.java.name -> p.writeTypedObject(intent,0)
                    "android.app.IApplicationThread","android.content.IIntentReceiver",IBinder::class.java.name -> p.writeStrongBinder(null)
                    Bundle::class.java.name -> p.writeTypedObject(null as Bundle?,0)
                    String::class.java.name -> p.writeString(null)
                    strings -> p.writeStringArray(null)
                    "int" -> p.writeInt(if(index==schema.appOpIndex) -1 else 0)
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
