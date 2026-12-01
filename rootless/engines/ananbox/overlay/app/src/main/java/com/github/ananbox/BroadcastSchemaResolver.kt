package com.github.ananbox

import java.lang.reflect.Method

/** Local metadata lookup only: never sends probe transactions to system_server. */
internal object BroadcastSchemaResolver {
    data class Schema(val code: Int, val method: Method, val source: String, val appOpIndex: Int)

    private val legacy = listOf(
        "android.app.IApplicationThread", "android.content.Intent", "java.lang.String",
        "android.content.IIntentReceiver", "int", "java.lang.String", "android.os.Bundle",
        "[Ljava.lang.String;", "int", "android.os.Bundle", "boolean", "boolean", "int"
    )
    private val withFeature = listOf(
        "android.app.IApplicationThread", "java.lang.String", "android.content.Intent",
        "java.lang.String", "android.content.IIntentReceiver", "int", "java.lang.String",
        "android.os.Bundle", "[Ljava.lang.String;", "[Ljava.lang.String;", "[Ljava.lang.String;",
        "int", "android.os.Bundle", "boolean", "boolean", "int"
    )

    fun appOpIndex(name: String, parameterNames: List<String>): Int? {
        return when {
            name == "broadcastIntent" && parameterNames == legacy -> 8
            name == "broadcastIntentWithFeature" && parameterNames == withFeature -> 11
            else -> null
        }
    }

    /** Hidden members may be filtered out at this target SDK; no exemptions. */
    fun resolveCode(stub: Class<*>, name: String): Pair<Int, String>? {
        val fieldCode = runCatching {
            stub.getDeclaredField("TRANSACTION_" + name).let {
                it.isAccessible = true
                it.getInt(null)
            }
        }.getOrNull()
        if (fieldCode != null && fieldCode > 0) return fieldCode to "transaction field"
        val names = runCatching {
            stub.getDeclaredMethod("getDefaultTransactionName", Int::class.javaPrimitiveType!!).also {
                it.isAccessible = true
            }
        }.getOrNull() ?: return null
        // getDefaultTransactionName is a local generated AIDL metadata function,
        // not IBinder.transact. Stop if reflection is denied.
        val matches = mutableListOf<Int>()
        for (code in 1..1024) {
            val value = runCatching { names.invoke(null, code) }.getOrElse { return null }
            if (value == name) matches += code
        }
        return matches.singleOrNull()?.let { it to "local transaction-name table" }
    }

    fun resolve(stub: Class<*>, iface: Class<*>, report: (String) -> Unit): Schema? {
        val methods = (stub.methods.toList() + iface.methods.toList()).distinctBy {
            it.name + it.parameterTypes.joinToString { type -> type.name }
        }
        for (name in listOf("broadcastIntentWithFeature", "broadcastIntent")) {
            val method = methods.firstOrNull {
                it.name == name && appOpIndex(name, it.parameterTypes.map { t -> t.name }) != null
            }
            if (method == null) {
                report("Binder metadata: $name signature absent or inaccessible")
                continue
            }
            val code = resolveCode(stub, name)
            if (code == null) {
                report("Binder metadata: $name transaction identifier inaccessible")
                continue
            }
            val index = appOpIndex(name, method.parameterTypes.map { it.name }) ?: continue
            return Schema(code.first, method, code.second, index)
        }
        return null
    }
}
