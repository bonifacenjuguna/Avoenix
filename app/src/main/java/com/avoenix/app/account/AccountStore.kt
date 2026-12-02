package com.avoenix.app.account

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Where the account lives. The manager only knows this interface, so storage can change without touching the rules. */
interface AccountStore {
    fun load(): AccountData
    /** Returns false if nothing was written. Implementations must not leave a half-written record behind. */
    fun save(data: AccountData): Boolean
}

/**
 * One JSON file in the app's private storage. It holds no tokens and no secrets: only the local profile and the
 * provider ids that were linked. It is deliberately NOT part of the "avoenix" preferences, so a backup or a restore
 * (which only touch whitelisted preferences) can never read it or overwrite it.
 *
 * Writes go to a temporary file first and are then moved into place, so an interrupted write leaves the old file intact.
 */
class FileAccountStore(private val file: File, private val log: (String) -> Unit = {}) : AccountStore {

    override fun load(): AccountData {
        if (!file.exists()) return AccountData()
        return try {
            parse(String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
        } catch (e: Exception) {
            // Unreadable (damaged, or written by a newer version). Keep it aside instead of overwriting it.
            log("Stored account file unreadable (${e.javaClass.simpleName}); kept aside as .unreadable")
            runCatching { Files.move(file.toPath(), File(file.parentFile, file.name + ".unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING) }
            AccountData()
        }
    }

    override fun save(data: AccountData): Boolean = try {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        Files.write(tmp.toPath(), serialize(data).toByteArray(StandardCharsets.UTF_8))
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        true
    } catch (e: Exception) {
        log("Account file write failed (${e.javaClass.simpleName})")
        false
    }

    companion object {
        const val VERSION = 2 // 2 adds email and pictureUrl to providers; version 1 files still load

        fun serialize(data: AccountData): String = JSONObject().apply {
            put("version", VERSION)
            put("active", data.activeUserId?.toString() ?: JSONObject.NULL)
            put("accounts", JSONArray().also { arr ->
                data.accounts.forEach { a ->
                    arr.put(JSONObject().apply {
                        put("userId", a.userId.toString())
                        put("displayName", a.displayName)
                        put("avatar", a.avatar)
                        put("createdAt", a.createdAt)
                        put("updatedAt", a.updatedAt)
                        put("providers", JSONArray().also { ps ->
                            a.linkedProviders.forEach { l ->
                                ps.put(JSONObject().put("provider", l.provider.name).put("providerUserId", l.providerUserId).put("linkedAt", l.linkedAt)
                                    .put("email", l.email ?: JSONObject.NULL).put("emailVerified", l.emailVerified)
                                    .put("pictureUrl", l.pictureUrl ?: JSONObject.NULL))
                            }
                        })
                    })
                }
            })
        }.toString()

        fun parse(text: String): AccountData {
            val root = JSONObject(text)
            require(root.getInt("version") <= VERSION) { "newer format" }
            val arr = root.getJSONArray("accounts")
            val accounts = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val ps = o.getJSONArray("providers")
                LocalAccount(
                    userId = UUID.fromString(o.getString("userId")),
                    displayName = o.getString("displayName"),
                    avatar = o.optString("avatar", AvatarRefs.DEFAULT),
                    linkedProviders = (0 until ps.length()).mapNotNull { j ->
                        val p = ps.getJSONObject(j)
                        // Links to a provider that no longer exists (Facebook, removed) are skipped; the account itself is kept.
                        val provider = Provider.entries.firstOrNull { it.name == p.getString("provider") } ?: return@mapNotNull null
                        LinkedProvider(
                            provider, p.getString("providerUserId"), p.getLong("linkedAt"),
                            email = if (p.isNull("email")) null else p.optString("email").ifBlank { null },
                            emailVerified = p.optBoolean("emailVerified", false),
                            pictureUrl = if (p.isNull("pictureUrl")) null else p.optString("pictureUrl").ifBlank { null }
                        )
                    },
                    createdAt = o.getLong("createdAt"),
                    updatedAt = o.getLong("updatedAt")
                )
            }
            val active = if (root.isNull("active")) null else UUID.fromString(root.getString("active"))
            return AccountData(accounts, active)
        }
    }
}
