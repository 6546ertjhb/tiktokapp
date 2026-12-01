package com.tiktokcommentmanager.mobile.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest

data class CommentItem(
    val commentUid: String,
    val videoUrl: String,
    val username: String,
    val commentText: String,
    val likesCount: Int,
)

class VisitDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "tiktok_comment_manager_mobile.db"
        private const val DB_VERSION = 1

        @Volatile
        private var INSTANCE: VisitDatabaseHelper? = null

        fun getInstance(context: Context): VisitDatabaseHelper {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: VisitDatabaseHelper(context.applicationContext).also {
                    it.setWriteAheadLoggingEnabled(true)
                    INSTANCE = it
                }
            }
        }

        fun normalizeUsername(raw: String): String {
            var handle = raw.trim().lowercase()
            if (handle.contains("/@")) {
                handle = handle.substringAfter("/@")
            }
            handle = handle.trimStart('@')
                .substringBefore('?')
                .substringBefore('/')
                .substringBefore('#')
                .trim()
            return handle
        }

        fun normalizeVideoUrl(raw: String): String {
            return raw.trim().substringBefore('?').trimEnd('/')
        }

        fun buildCommentUid(videoUrl: String, username: String, text: String): String {
            val base = "${normalizeVideoUrl(videoUrl).lowercase()}|${normalizeUsername(username)}|${text.trim()}"
            val digest = MessageDigest.getInstance("SHA-256").digest(base.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS slot_configs (
                slot_index INTEGER PRIMARY KEY,
                video_url TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS visited_profiles (
                username_key TEXT PRIMARY KEY,
                profile_url TEXT NOT NULL,
                video_url TEXT NOT NULL DEFAULT '',
                chrome_slot INTEGER NOT NULL DEFAULT 1,
                visited_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS comments (
                comment_uid TEXT PRIMARY KEY,
                video_url TEXT NOT NULL,
                username TEXT NOT NULL,
                comment_text TEXT NOT NULL,
                likes_count INTEGER NOT NULL DEFAULT 0,
                is_visited INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS app_settings (
                setting_key TEXT PRIMARY KEY,
                setting_value TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    @Synchronized
    fun saveSlotVideoUrl(slotIndex: Int, videoUrl: String) {
        val values = ContentValues().apply {
            put("slot_index", slotIndex)
            put("video_url", videoUrl.trim())
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("slot_configs", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun getSlotVideoUrls(maxSlots: Int = 3): List<String> {
        val out = MutableList(maxSlots) { "" }
        readableDatabase.rawQuery(
            "SELECT slot_index, video_url FROM slot_configs ORDER BY slot_index ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val idx = cursor.getInt(0)
                val url = cursor.getString(1) ?: ""
                if (idx in 0 until maxSlots) {
                    out[idx] = url
                }
            }
        }
        return out
    }

    @Synchronized
    fun saveSetting(key: String, value: String) {
        val values = ContentValues().apply {
            put("setting_key", key)
            put("setting_value", value)
        }
        writableDatabase.insertWithOnConflict("app_settings", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun getSetting(key: String, defaultValue: String = ""): String {
        readableDatabase.rawQuery(
            "SELECT setting_value FROM app_settings WHERE setting_key = ?",
            arrayOf(key)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0) ?: defaultValue
            }
        }
        return defaultValue
    }

    @Synchronized
    fun getAllVisitedUsernames(): MutableSet<String> {
        val set = mutableSetOf<String>()
        readableDatabase.rawQuery("SELECT username_key FROM visited_profiles", null).use { cursor ->
            while (cursor.moveToNext()) {
                val u = cursor.getString(0)?.trim().orEmpty()
                if (u.isNotEmpty()) set.add(u)
            }
        }
        return set
    }

    @Synchronized
    fun markProfileVisited(username: String, videoUrl: String, chromeSlot: Int) {
        val key = normalizeUsername(username)
        if (key.isEmpty()) return
        val values = ContentValues().apply {
            put("username_key", key)
            put("profile_url", "https://www.tiktok.com/@$key")
            put("video_url", normalizeVideoUrl(videoUrl))
            put("chrome_slot", chromeSlot)
            put("visited_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("visited_profiles", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        writableDatabase.execSQL(
            "UPDATE comments SET is_visited = 1 WHERE LOWER(username) = ?",
            arrayOf(key)
        )
    }

    @Synchronized
    fun upsertComments(videoUrl: String, items: List<CommentItem>): Int {
        if (items.isEmpty()) return 0
        val cleanUrl = normalizeVideoUrl(videoUrl)
        var inserted = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (item in items) {
                val values = ContentValues().apply {
                    put("comment_uid", item.commentUid)
                    put("video_url", cleanUrl)
                    put("username", item.username)
                    put("comment_text", item.commentText)
                    put("likes_count", item.likesCount)
                }
                val rowId = db.insertWithOnConflict("comments", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                if (rowId != -1L) inserted++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    @Synchronized
    fun getCommentCountForVideo(videoUrl: String): Int {
        val cleanUrl = normalizeVideoUrl(videoUrl)
        if (cleanUrl.isEmpty()) return 0
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM comments WHERE video_url = ?",
            arrayOf(cleanUrl)
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getInt(0)
        }
        return 0
    }

    @Synchronized
    fun getTotalCommentsCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM comments", null).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getInt(0)
        }
        return 0
    }

    @Synchronized
    fun getUniqueVisitedCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM visited_profiles", null).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getInt(0)
        }
        return 0
    }
}
