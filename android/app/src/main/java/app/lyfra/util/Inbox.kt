package app.lyfra.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.InboxMessageEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * The Chat tab's storage: messages in the encrypted database, photos as encrypted files in the app's
 * private folder (AES-256-GCM, key in the Android Keystore). Nothing is uploaded; Claude fetches a
 * photo over the live link only when it asks for it.
 */
object Inbox {
    /** Long side in pixels: plenty to read a plate or a machine display, small enough to send quickly. */
    private const val MAX_SIDE = 1280

    private fun dir(ctx: Context) = File(ctx.filesDir, "inbox").apply { mkdirs() }
    private fun key(ctx: Context) = MasterKey.Builder(ctx, "lyfra_inbox_key").setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    private fun enc(ctx: Context, f: File) = EncryptedFile.Builder(ctx, f, key(ctx), EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB).build()

    /** Shrinks the picked/taken photo (applying its rotation), encrypts it, and returns its file name. */
    fun savePhoto(ctx: Context, uri: Uri): String {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
            val (w, h) = info.size.width to info.size.height
            val s = minOf(1f, MAX_SIDE.toFloat() / maxOf(w, h))
            dec.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        bmp.recycle()
        val name = UUID.randomUUID().toString() + ".jpg"
        enc(ctx, File(dir(ctx), name)).openFileOutput().use { it.write(bytes) }
        return name
    }

    fun readPhoto(ctx: Context, name: String): ByteArray? = runCatching {
        val f = File(dir(ctx), name)
        if (!f.exists()) null else enc(ctx, f).openFileInput().use { it.readBytes() }
    }.getOrNull()

    fun bitmap(ctx: Context, name: String): Bitmap? = readPhoto(ctx, name)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    suspend fun send(ctx: Context, db: LyfraDatabase, text: String?, photo: String?) {
        db.plans().upsertInbox(InboxMessageEntity(UUID.randomUUID().toString(), System.currentTimeMillis(), "me",
            text?.trim()?.takeIf { it.isNotEmpty() }?.take(2000), photo, "pending", null, null, null))
    }

    suspend fun delete(ctx: Context, db: LyfraDatabase, m: InboxMessageEntity) {
        m.photo?.let { File(dir(ctx), it).delete() }
        db.plans().inboxDelete(m.id)
    }

    /** Removes messages (and their photos) older than [days] days. @return how many. */
    suspend fun clearOlderThan(ctx: Context, db: LyfraDatabase, days: Int): Int {
        val before = System.currentTimeMillis() - days * 86_400_000L
        db.plans().inboxBefore(before).forEach { m -> m.photo?.let { File(dir(ctx), it).delete() } }
        return db.plans().inboxDeleteBefore(before)
    }
}
