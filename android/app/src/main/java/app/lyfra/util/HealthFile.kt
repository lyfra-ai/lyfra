package app.lyfra.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.HealthProfileEntity
import app.lyfra.core.data.entity.HealthRecordEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * The user's health file: a profile (conditions, allergies, medications, diet…) and documents they upload (lab reports,
 * prescriptions, scans). Pages are stored as JPEGs encrypted with a Keystore key in the app's private folder; PDFs are
 * rendered to pages on the phone. Nothing is uploaded: Claude fetches a page over the live link only when it reads one.
 */
object HealthFile {
    private const val MAX_SIDE = 2000 // lab tables need to stay readable
    const val MAX_PAGES = 20
    val KINDS = listOf("lab", "prescription", "scan", "report", "vaccination", "other")
    val KIND_LABEL = mapOf("lab" to "Lab report", "prescription" to "Prescription", "scan" to "Scan / X-ray", "report" to "Doctor's report",
        "vaccination" to "Vaccination", "other" to "Other")
    val KIND_EMOJI = mapOf("lab" to "🧪", "prescription" to "💊", "scan" to "🩻", "report" to "🩺", "vaccination" to "💉", "other" to "📄")

    /** Profile keys (all optional). Lists are stored as JSON arrays. */
    val PROFILE_KEYS = listOf("birth_year", "sex", "height_cm", "blood_group", "diet", "conditions", "allergies", "medications", "family_history", "doctor_notes")
    val LIST_KEYS = setOf("conditions", "allergies", "medications", "family_history")

    private fun dir(ctx: Context) = File(ctx.filesDir, "records").apply { mkdirs() }
    private fun key(ctx: Context) = MasterKey.Builder(ctx, "lyfra_records_key").setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    private fun enc(ctx: Context, f: File) = EncryptedFile.Builder(ctx, f, key(ctx), EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB).build()

    private fun save(ctx: Context, bmp: Bitmap): String {
        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val name = UUID.randomUUID().toString() + ".jpg"
        enc(ctx, File(dir(ctx), name)).openFileOutput().use { it.write(bytes) }
        return name
    }

    private fun scaled(w: Int, h: Int): Pair<Int, Int> { val s = minOf(1f, MAX_SIDE.toFloat() / maxOf(w, h)); return (w * s).toInt().coerceAtLeast(1) to (h * s).toInt().coerceAtLeast(1) }

    /** Turn picked files (images or PDFs) into encrypted page images. */
    fun importPages(ctx: Context, uris: List<Uri>): List<String> {
        val out = mutableListOf<String>()
        for (u in uris) {
            if (out.size >= MAX_PAGES) break
            val mime = ctx.contentResolver.getType(u) ?: ""
            if (mime == "application/pdf" || u.toString().endsWith(".pdf", true)) {
                ctx.contentResolver.openFileDescriptor(u, "r")?.use { fd ->
                    PdfRenderer(fd).use { pdf ->
                        for (i in 0 until pdf.pageCount) {
                            if (out.size >= MAX_PAGES) break
                            pdf.openPage(i).use { page ->
                                // Render at ~2x the PDF's point size, capped, on white (PDFs are transparent).
                                val (w, h) = scaled(page.width * 2, page.height * 2)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                out += save(ctx, bmp); bmp.recycle()
                            }
                        }
                    }
                }
            } else {
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, u)) { d, info, _ ->
                    val (w, h) = scaled(info.size.width, info.size.height); d.setTargetSize(w, h); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                out += save(ctx, bmp); bmp.recycle()
            }
        }
        return out
    }

    fun pages(r: HealthRecordEntity): List<String> = r.pages?.split(",")?.filter { it.isNotBlank() } ?: emptyList()

    fun readPage(ctx: Context, name: String): ByteArray? = runCatching {
        val f = File(dir(ctx), name); if (!f.exists()) null else enc(ctx, f).openFileInput().use { it.readBytes() }
    }.getOrNull()

    fun bitmap(ctx: Context, name: String, sample: Int = 1): Bitmap? = readPage(ctx, name)?.let {
        BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    suspend fun add(ctx: Context, db: LyfraDatabase, date: String, kind: String, title: String, notes: String?, pages: List<String>): HealthRecordEntity {
        val now = System.currentTimeMillis()
        val r = HealthRecordEntity(UUID.randomUUID().toString(), now, date, kind, title.take(120), pages.joinToString(","), notes?.take(1000), null, null, now)
        db.plans().upsertHealthRecord(r)
        return r
    }

    suspend fun delete(ctx: Context, db: LyfraDatabase, r: HealthRecordEntity) {
        pages(r).forEach { File(dir(ctx), it).delete() }
        db.plans().deleteHealthRecord(r.id)
    }

    // ---------- profile ----------

    suspend fun profile(db: LyfraDatabase): Map<String, String> = db.plans().profile().associate { it.key to it.value }

    fun list(v: String?): List<String> = v?.let { runCatching { JSONArray(it).let { a -> (0 until a.length()).map { i -> a.getString(i) } } }.getOrNull() } ?: emptyList()

    suspend fun setProfile(db: LyfraDatabase, key: String, value: String?) {
        if (value.isNullOrBlank() || value == "[]") db.plans().deleteProfile(key)
        else db.plans().upsertProfile(HealthProfileEntity(key, value.take(4000), System.currentTimeMillis()))
    }

    /** The profile as JSON for Claude: lists as arrays, numbers as numbers. */
    suspend fun profileJson(db: LyfraDatabase): JSONObject {
        val p = profile(db)
        val o = JSONObject()
        for ((k, v) in p) when {
            k in LIST_KEYS -> o.put(k, JSONArray(list(v)))
            k in setOf("birth_year", "height_cm") -> o.put(k, v.toDoubleOrNull() ?: v)
            else -> o.put(k, v)
        }
        return o
    }

    fun recordJson(r: HealthRecordEntity) = JSONObject().put("id", r.id).put("date", r.date).put("kind", r.kind).put("title", r.title)
        .put("pages", pages(r).size).put("notes", r.notes ?: JSONObject.NULL).put("summary", r.summary ?: JSONObject.NULL)
        .put("values", r.valuesJson?.let { runCatching { JSONArray(it) }.getOrNull() } ?: JSONArray())
        .put("added", r.ts).put("updated", r.updatedAt)
}
