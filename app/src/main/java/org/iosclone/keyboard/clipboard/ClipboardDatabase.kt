package org.iosclone.keyboard.clipboard

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

class ClipboardDatabase(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
    private val settings = context.applicationContext.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE)

    /** Settings > Clipboard > Delete Old Items: removes unpinned clips older than that (0 = keep). */
    fun removeExpired(now: Long = System.currentTimeMillis()) {
        val minutes = settings.getInt("clipboard_expiry_minutes", 0)
        if (minutes <= 0) return
        try {
            val cutoff = (now - minutes * 60_000L).toString()
            deleteImageFilesForQuery("$COLUMN_PINNED = 0 AND $COLUMN_TIMESTAMP < ?", arrayOf(cutoff))
            writableDatabase.delete(TABLE_NAME, "$COLUMN_PINNED = 0 AND $COLUMN_TIMESTAMP < ?", arrayOf(cutoff))
        } catch (_: Exception) {}
    }

    companion object {
        private const val DATABASE_NAME = "ios_clipboard.db"
        private const val DATABASE_VERSION = 2
        private const val TABLE_NAME = "clips"
        private const val COLUMN_ID = "id"
        private const val COLUMN_TEXT = "text"
        private const val COLUMN_TIMESTAMP = "timestamp"
        private const val COLUMN_PINNED = "is_pinned"
        private const val COLUMN_HTML = "html_text"
        private const val COLUMN_IMAGE_PATH = "image_path"
        private const val COLUMN_MIME_TYPE = "mime_type"
    }

    override fun onCreate(db: SQLiteDatabase) {
        val sql = """
            CREATE TABLE $TABLE_NAME (
                $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_TEXT TEXT NOT NULL,
                $COLUMN_TIMESTAMP INTEGER,
                $COLUMN_PINNED INTEGER DEFAULT 0,
                $COLUMN_HTML TEXT,
                $COLUMN_IMAGE_PATH TEXT,
                $COLUMN_MIME_TYPE TEXT
            )
        """.trimIndent()
        db.execSQL(sql)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN $COLUMN_HTML TEXT")
                db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN $COLUMN_IMAGE_PATH TEXT")
                db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN $COLUMN_MIME_TYPE TEXT")
                return
            } catch (_: Exception) {}
        }
        db.execSQL("DROP TABLE IF EXISTS $TABLE_NAME")
        onCreate(db)
    }

    fun addClip(text: String, htmlText: String? = null): Long {
        if (text.isBlank()) return -1
        val db = writableDatabase

        val cursor = db.query(
            TABLE_NAME,
            arrayOf(COLUMN_ID, COLUMN_PINNED),
            "$COLUMN_TEXT = ? AND ($COLUMN_IMAGE_PATH IS NULL OR $COLUMN_IMAGE_PATH = '')",
            arrayOf(text),
            null,
            null,
            null
        )
        val id = if (cursor.moveToFirst()) {
            val existingId = cursor.getLong(0)
            cursor.close()
            val values = ContentValues().apply {
                put(COLUMN_TIMESTAMP, System.currentTimeMillis())
                if (htmlText != null) put(COLUMN_HTML, htmlText)
            }
            db.update(TABLE_NAME, values, "$COLUMN_ID = ?", arrayOf(existingId.toString()))
            existingId
        } else {
            cursor.close()
            val values = ContentValues().apply {
                put(COLUMN_TEXT, text)
                put(COLUMN_TIMESTAMP, System.currentTimeMillis())
                put(COLUMN_PINNED, 0)
                put(COLUMN_HTML, htmlText)
                putNull(COLUMN_IMAGE_PATH)
                putNull(COLUMN_MIME_TYPE)
            }
            db.insert(TABLE_NAME, null, values)
        }

        pruneOldClips(db)
        return id
    }

    fun addImageClip(imagePath: String, mimeType: String, label: String = "Image"): Long {
        if (imagePath.isBlank()) return -1
        val db = writableDatabase

        val cursor = db.query(
            TABLE_NAME,
            arrayOf(COLUMN_ID),
            "$COLUMN_IMAGE_PATH = ?",
            arrayOf(imagePath),
            null,
            null,
            null
        )
        val id = if (cursor.moveToFirst()) {
            val existingId = cursor.getLong(0)
            cursor.close()
            val values = ContentValues().apply {
                put(COLUMN_TIMESTAMP, System.currentTimeMillis())
                put(COLUMN_MIME_TYPE, mimeType)
            }
            db.update(TABLE_NAME, values, "$COLUMN_ID = ?", arrayOf(existingId.toString()))
            existingId
        } else {
            cursor.close()
            val values = ContentValues().apply {
                put(COLUMN_TEXT, label)
                put(COLUMN_TIMESTAMP, System.currentTimeMillis())
                put(COLUMN_PINNED, 0)
                putNull(COLUMN_HTML)
                put(COLUMN_IMAGE_PATH, imagePath)
                put(COLUMN_MIME_TYPE, mimeType)
            }
            db.insert(TABLE_NAME, null, values)
        }

        pruneOldClips(db)
        return id
    }

    private fun deleteImageFilesForQuery(whereClause: String, whereArgs: Array<String>?) {
        try {
            val db = readableDatabase
            db.query(TABLE_NAME, arrayOf(COLUMN_IMAGE_PATH), whereClause, whereArgs, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0)
                    if (!path.isNullOrBlank()) {
                        try { File(path).delete() } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun pruneOldClips(db: SQLiteDatabase) {
        val where = """
            $COLUMN_PINNED = 0
            AND $COLUMN_ID NOT IN (
                SELECT $COLUMN_ID FROM $TABLE_NAME
                WHERE $COLUMN_PINNED = 0
                ORDER BY $COLUMN_TIMESTAMP DESC
                LIMIT 50
            )
        """.trimIndent()
        try {
            db.query(TABLE_NAME, arrayOf(COLUMN_IMAGE_PATH), where, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0)
                    if (!path.isNullOrBlank()) {
                        try { File(path).delete() } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {}
        db.execSQL("DELETE FROM $TABLE_NAME WHERE $where")
    }

    fun getAllClips(): List<ClipboardEntry> {
        val result = mutableListOf<ClipboardEntry>()
        removeExpired()
        val db = readableDatabase
        val cursor = db.query(
            TABLE_NAME,
            null,
            null,
            null,
            null,
            null,
            "$COLUMN_PINNED DESC, $COLUMN_TIMESTAMP DESC"
        )
        cursor.use {
            val idCol = it.getColumnIndexOrThrow(COLUMN_ID)
            val textCol = it.getColumnIndexOrThrow(COLUMN_TEXT)
            val timeCol = it.getColumnIndexOrThrow(COLUMN_TIMESTAMP)
            val pinnedCol = it.getColumnIndexOrThrow(COLUMN_PINNED)
            val htmlCol = it.getColumnIndex(COLUMN_HTML)
            val imgCol = it.getColumnIndex(COLUMN_IMAGE_PATH)
            val mimeCol = it.getColumnIndex(COLUMN_MIME_TYPE)

            while (it.moveToNext()) {
                val imgPath = if (imgCol >= 0) it.getString(imgCol) else null
                if (!imgPath.isNullOrBlank() && !File(imgPath).exists()) continue
                result.add(
                    ClipboardEntry(
                        id = it.getLong(idCol),
                        text = it.getString(textCol),
                        timestamp = it.getLong(timeCol),
                        isPinned = it.getInt(pinnedCol) == 1,
                        htmlText = if (htmlCol >= 0) it.getString(htmlCol) else null,
                        imagePath = imgPath,
                        mimeType = if (mimeCol >= 0) it.getString(mimeCol) else null
                    )
                )
            }
        }
        return result
    }

    fun setPinned(id: Long, isPinned: Boolean) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COLUMN_PINNED, if (isPinned) 1 else 0)
        }
        db.update(TABLE_NAME, values, "$COLUMN_ID = ?", arrayOf(id.toString()))
    }

    fun deleteClip(id: Long) {
        deleteImageFilesForQuery("$COLUMN_ID = ?", arrayOf(id.toString()))
        val db = writableDatabase
        db.delete(TABLE_NAME, "$COLUMN_ID = ?", arrayOf(id.toString()))
    }

    fun clearAll() {
        deleteImageFilesForQuery("$COLUMN_PINNED = 0", null)
        val db = writableDatabase
        db.delete(TABLE_NAME, "$COLUMN_PINNED = 0", null)
    }
}
