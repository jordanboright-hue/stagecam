// GallerySaver - copies captures from the glasses into the phone's gallery
//
// The sample app only keeps captures in a temporary cache. StageCam saves every photo to
// Pictures/StageCam and every video to Movies/StageCam so they show up in Google Photos / Files.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object GallerySaver {
  private const val TAG = "StageCam:GallerySaver"
  private const val FOLDER = "StageCam"

  fun timestamp(): String = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

  /** Copies a recorded clip (a content:// URI from the recorder) into Movies/StageCam. */
  suspend fun saveVideo(context: Context, source: Uri, baseName: String): Uri? =
      withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
              put(MediaStore.Video.Media.DISPLAY_NAME, "$baseName.mp4")
              put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
              put(
                  MediaStore.Video.Media.RELATIVE_PATH,
                  "${Environment.DIRECTORY_MOVIES}/$FOLDER",
              )
              put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        val target =
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null
        try {
          resolver.openInputStream(source).use { input ->
            resolver.openOutputStream(target).use { output ->
              if (input == null || output == null) error("Could not open streams")
              input.copyTo(output)
            }
          }
          values.clear()
          values.put(MediaStore.Video.Media.IS_PENDING, 0)
          resolver.update(target, values, null, null)
          target
        } catch (e: Exception) {
          Log.e(TAG, "Failed to save video", e)
          resolver.delete(target, null, null)
          null
        }
      }

  /** Copies a saved video to a place the user picked (a content:// URI from the "Save to" picker). */
  suspend fun copy(context: Context, source: Uri, dest: Uri): Boolean =
      withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        try {
          resolver.openInputStream(source).use { input ->
            resolver.openOutputStream(dest, "wt").use { output ->
              if (input == null || output == null) error("Could not open streams")
              input.copyTo(output)
            }
          }
          true
        } catch (e: Exception) {
          Log.e(TAG, "Failed to copy video", e)
          runCatching { android.provider.DocumentsContract.deleteDocument(resolver, dest) }
          false
        }
      }

  /** Saves a still photo into Pictures/StageCam as a JPEG. */
  suspend fun savePhoto(context: Context, bitmap: Bitmap, baseName: String): Uri? =
      withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
              put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.jpg")
              put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
              put(
                  MediaStore.Images.Media.RELATIVE_PATH,
                  "${Environment.DIRECTORY_PICTURES}/$FOLDER",
              )
              put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val target =
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null
        try {
          resolver.openOutputStream(target).use { output ->
            if (output == null) error("Could not open output stream")
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
          }
          values.clear()
          values.put(MediaStore.Images.Media.IS_PENDING, 0)
          resolver.update(target, values, null, null)
          target
        } catch (e: Exception) {
          Log.e(TAG, "Failed to save photo", e)
          resolver.delete(target, null, null)
          null
        }
      }
}
