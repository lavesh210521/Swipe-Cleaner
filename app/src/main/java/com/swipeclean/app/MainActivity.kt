package com.swipeclean.app

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.view.MotionEvent
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var card: ImageView
    private lateinit var keepLabel: TextView
    private lateinit var deleteLabel: TextView
    private lateinit var counter: TextView
    private lateinit var empty: TextView
    private lateinit var btnDelete: Button
    private lateinit var btnKeep: Button
    private lateinit var btnUndo: Button
    private lateinit var btnReview: Button

    private val exec = Executors.newFixedThreadPool(2)
    private val cache = LruCache<Long, Bitmap>(4)
    private var ids: List<Long> = emptyList()
    private var index = 0
    private val toDelete = LinkedHashSet<Long>()
    private val history = ArrayDeque<Pair<Long, Boolean>>() // id, kept?
    private var busy = false
    private var downX = 0f

    private val prefs by lazy { getSharedPreferences("swipeclean", MODE_PRIVATE) }
    private fun keptSet(): MutableSet<String> =
        HashSet(prefs.getStringSet("kept", emptySet()) ?: emptySet())

    private fun uriOf(id: Long): Uri =
        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        card = findViewById(R.id.card)
        keepLabel = findViewById(R.id.keepLabel)
        deleteLabel = findViewById(R.id.deleteLabel)
        counter = findViewById(R.id.counter)
        empty = findViewById(R.id.empty)
        btnDelete = findViewById(R.id.btnDelete)
        btnKeep = findViewById(R.id.btnKeep)
        btnUndo = findViewById(R.id.btnUndo)
        btnReview = findViewById(R.id.btnReview)

        btnDelete.setOnClickListener { fling(false) }
        btnKeep.setOnClickListener { fling(true) }
        btnUndo.setOnClickListener { undo() }
        btnReview.setOnClickListener { requestDelete() }
        setupSwipe()

        val perm = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) loadList()
        else requestPermissions(arrayOf(perm), 1)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) loadList()
        else {
            empty.text = "Photo permission is required.\nGrant it in Settings → Apps → SwipeClean."
            empty.visibility = TextView.VISIBLE
        }
    }

    private fun loadList() {
        exec.execute {
            val kept = keptSet()
            val list = ArrayList<Long>()
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID), null, null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (!kept.contains(id.toString())) list.add(id)
                }
            }
            runOnUiThread {
                ids = list; index = 0; history.clear(); toDelete.clear()
                showCurrent()
            }
        }
    }

    private fun setupSwipe() {
        card.setOnTouchListener { v, e ->
            if (busy || index >= ids.size) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    v.translationX = dx
                    v.rotation = dx / 40f
                    keepLabel.alpha = (dx / 300f).coerceIn(0f, 1f)
                    deleteLabel.alpha = (-dx / 300f).coerceIn(0f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = e.rawX - downX
                    if (abs(dx) > v.width / 3f) fling(dx > 0) else resetCard(true)
                    true
                }
                else -> false
            }
        }
    }

    private fun resetCard(animate: Boolean) {
        keepLabel.alpha = 0f; deleteLabel.alpha = 0f
        if (animate) card.animate().translationX(0f).rotation(0f).setDuration(150).start()
        else { card.translationX = 0f; card.rotation = 0f; card.alpha = 1f }
    }

    private fun fling(keep: Boolean) {
        if (busy || index >= ids.size) return
        busy = true
        val target = (if (keep) 1 else -1) * card.width * 1.5f
        (if (keep) keepLabel else deleteLabel).alpha = 1f
        card.animate().translationX(target).rotation(if (keep) 20f else -20f)
            .alpha(0f).setDuration(200).withEndAction {
                resetCard(false)
                decide(keep)
                busy = false
            }.start()
    }

    private fun decide(keep: Boolean) {
        val id = ids[index]
        history.addLast(id to keep)
        if (keep) prefs.edit().putStringSet("kept", keptSet().apply { add(id.toString()) }).apply()
        else toDelete.add(id)
        index++
        showCurrent()
    }

    private fun undo() {
        if (busy || history.isEmpty()) return
        val (id, kept) = history.removeLast()
        if (kept) prefs.edit().putStringSet("kept", keptSet().apply { remove(id.toString()) }).apply()
        else toDelete.remove(id)
        index--
        showCurrent()
    }

    private fun showCurrent() {
        resetCard(false)
        if (index < ids.size) {
            empty.visibility = TextView.GONE
            card.visibility = ImageView.VISIBLE
            val id = ids[index]
            val cached = cache.get(id)
            if (cached != null) card.setImageBitmap(cached)
            else {
                card.setImageBitmap(null)
                exec.execute {
                    val bmp = decode(id)
                    runOnUiThread {
                        if (index < ids.size && ids[index] == id) card.setImageBitmap(bmp)
                    }
                }
            }
            if (index + 1 < ids.size) preload(ids[index + 1])
        } else {
            card.visibility = ImageView.GONE
            empty.visibility = TextView.VISIBLE
            empty.text = if (ids.isEmpty()) "No photos to review 🎉"
            else "All done! 🎉\nTap the button below to delete the ${toDelete.size} marked photos."
        }
        counter.text = "${minOf(index + 1, ids.size)} / ${ids.size}   •   ${toDelete.size} marked for deletion"
        btnReview.text = "Delete ${toDelete.size} marked photos"
        btnReview.isEnabled = toDelete.isNotEmpty()
        btnUndo.isEnabled = history.isNotEmpty()
    }

    private fun preload(id: Long) {
        if (cache.get(id) != null) return
        exec.execute { decode(id) }
    }

    private fun decode(id: Long): Bitmap? {
        cache.get(id)?.let { return it }
        return try {
            val uri = uriOf(id)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var s = 1
            val max = 1600
            while (bounds.outWidth / (s * 2) >= max || bounds.outHeight / (s * 2) >= max) s *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = s }
            var bmp = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val orient = contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            val m = Matrix()
            when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            }
            if (!m.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            cache.put(id, bmp)
            bmp
        } catch (e: Exception) { null }
    }

    private fun requestDelete() {
        if (toDelete.isEmpty()) return
        val uris = toDelete.map { uriOf(it) }
        val pi = MediaStore.createDeleteRequest(contentResolver, uris)
        startIntentSenderForResult(pi.intentSender, 42, null, 0, 0, 0)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42) {
            if (resultCode == RESULT_OK) {
                Toast.makeText(this, "Deleted ${toDelete.size} photos", Toast.LENGTH_SHORT).show()
                cache.evictAll()
                loadList()
            } else {
                Toast.makeText(this, "Deletion cancelled", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
