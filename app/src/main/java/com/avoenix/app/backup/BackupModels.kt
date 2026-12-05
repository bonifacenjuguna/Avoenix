package com.avoenix.app.backup

/**
 * What a backup can contain. Every category is shown to the user and can be switched off.
 * Not backed up, by design: screenshots and recordings, collected observations, run and activity history,
 * crash logs, engine on/off switches (they depend on Android permissions), search history and one-time hints.
 */
enum class BackupCategory(val label: String, val blurb: String) {
    FLOWS("Flows", "Every flow with its steps, triggers, tags and folder"),
    OVERLAY("Overlay", "Orb and window size, opacity, tools, position and behaviour"),
    APPS("Supported apps", "Which apps are supported and what each one may do"),
    CAPTURE("Capture settings", "Recording quality and audio choice, not the captures themselves"),
    PREFERENCES("Preferences", "Theme, data categories, retention and view choices")
}

enum class BackupKind { FULL, FLOWS }

/** Everything that goes into one backup file. [flows] are flow JSON objects as text; [settings] are typed values. */
class BackupContent(val kind: BackupKind, val flows: List<String>, val settings: Map<String, Any>)

class FileInfo(val size: Long, val sha256: String)

class Manifest(
    val formatVersion: Int,
    val appVersion: String,
    val createdAt: Long,
    val kind: BackupKind,
    val categories: Set<BackupCategory>,
    val workflowCount: Int,
    val settingCount: Int,
    val files: Map<String, FileInfo>
)

class ParsedFlow(val id: String, val name: String, val json: String)

/** A backup that passed every check. Nothing in here has touched the app's data yet. */
class ParsedBackup(
    val manifest: Manifest,
    val flows: List<ParsedFlow>,
    val settings: Map<String, Any>,
    /** Things that were left out on purpose (unknown settings from a newer version, values out of range). */
    val warnings: List<String>,
    /** Present when the file was signed (a shared flow). [SignatureInfo.valid] says whether it still matches. Null for an unsigned file. */
    val signature: SignatureInfo? = null
)

/** Every way reading a backup can fail, each with wording that is safe to show the user. */
class BackupException(val code: Code, message: String) : Exception(message) {
    enum class Code { NOT_A_BACKUP, CORRUPTED, UNSUPPORTED_VERSION, TOO_LARGE, WRONG_PASSWORD, NEEDS_PASSWORD, UNSAFE, INVALID }
}
