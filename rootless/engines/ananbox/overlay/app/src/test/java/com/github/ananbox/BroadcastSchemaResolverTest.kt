package com.github.ananbox

import org.junit.Assert.*
import org.junit.Test

class BroadcastSchemaResolverTest {
    class FieldStub {
        companion object { @JvmField val TRANSACTION_broadcastIntent = 23 }
    }
    class NameStub {
        companion object {
            @JvmStatic fun getDefaultTransactionName(code: Int): String? =
                if (code == 47) "broadcastIntentWithFeature" else null
        }
    }
    class AmbiguousStub {
        companion object {
            @JvmStatic fun getDefaultTransactionName(code: Int): String? =
                if (code == 1 || code == 2) "broadcastIntent" else null
        }
    }
    @Test fun resolvesField() {
        assertEquals(23, BroadcastSchemaResolver.resolveCode(FieldStub::class.java, "broadcastIntent")?.first)
    }
    @Test fun resolvesNameTableWithoutField() {
        assertEquals(47, BroadcastSchemaResolver.resolveCode(NameStub::class.java, "broadcastIntentWithFeature")?.first)
    }
    @Test fun missingOrAmbiguousRejected() {
        assertNull(BroadcastSchemaResolver.resolveCode(Any::class.java,"broadcastIntent"))
        assertNull(BroadcastSchemaResolver.resolveCode(AmbiguousStub::class.java,"broadcastIntent"))
    }
    @Test fun verifiesExactParameterOrder() {
        val legacy = listOf("android.app.IApplicationThread","android.content.Intent","java.lang.String",
            "android.content.IIntentReceiver","int","java.lang.String","android.os.Bundle",
            "[Ljava.lang.String;","int","android.os.Bundle","boolean","boolean","int")
        val feature = listOf("android.app.IApplicationThread","java.lang.String","android.content.Intent",
            "java.lang.String","android.content.IIntentReceiver","int","java.lang.String","android.os.Bundle",
            "[Ljava.lang.String;","[Ljava.lang.String;","[Ljava.lang.String;","int","android.os.Bundle","boolean","boolean","int")
        assertEquals(8, BroadcastSchemaResolver.appOpIndex("broadcastIntent",legacy))
        assertEquals(11, BroadcastSchemaResolver.appOpIndex("broadcastIntentWithFeature",feature))
        assertNull(BroadcastSchemaResolver.appOpIndex("broadcastIntent",legacy.reversed()))
        assertNull(BroadcastSchemaResolver.appOpIndex("broadcastIntentWithFeature",feature.dropLast(1)))
    }
}
