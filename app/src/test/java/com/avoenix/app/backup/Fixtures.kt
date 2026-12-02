package com.avoenix.app.backup

object Fixtures {
    fun bytes(name: String): ByteArray =
        Fixtures::class.java.getResourceAsStream("/fixtures/$name")?.use { it.readBytes() } ?: error("missing fixture $name")

    fun flow(id: String, name: String = "Flow $id", enabled: Boolean = true, desc: String = "") =
        """{"id":"$id","name":"$name","desc":"$desc","pkg":"com.android.calculator2","trig":"MANUAL","trigV":"","steps":[],"branches":[],"fallbackStop":true,"max":1,"timeout":60000,"enabled":$enabled,"schema":2,"folder":"","tags":[]}"""
}

fun expectCode(code: BackupException.Code, block: () -> Unit) {
    try { block() } catch (e: BackupException) {
        org.junit.Assert.assertEquals("unexpected error: ${e.message}", code, e.code); return
    }
    org.junit.Assert.fail("expected $code but the input was accepted")
}
