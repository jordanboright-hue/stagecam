// StageLog - remembers today's timed stages between app launches
//
// Kept as a small JSON list in the app's preferences. Only stages from today are loaded, so the
// list starts fresh at each match; older times stay in Documents/StageCam as text files.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.StageResultUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

object StageLog {
  private const val TAG = "StageCam:StageLog"
  private const val KEY = "stage_log"
  private const val MAX_STAGES = 60

  /** "Stage03_2026-12-14_22-10-00" -> 3. */
  fun stageNumber(name: String): Int? =
      name.substringBefore('_').removePrefix("Stage").toIntOrNull()

  /** "Stage03_2026-12-14_22-10-00" -> "22:10". */
  fun timeOfDay(name: String): String =
      name.substringAfterLast('_').split('-').take(2).joinToString(":")

  private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

  /** Today's stages, newest first. */
  fun loadToday(prefs: SharedPreferences): List<StageResultUi> {
    val json = prefs.getString(KEY, null) ?: return emptyList()
    val day = "_${today()}_"
    return try {
      val array = JSONArray(json)
      (0 until array.length())
          .map { array.getJSONObject(it) }
          .filter { it.getString("name").contains(day) }
          .map { o ->
            val result =
                if (o.has("shots")) {
                  val shots = o.getJSONArray("shots")
                  StageResult(
                      beepAt = if (o.has("beepAt")) o.getDouble("beepAt") else null,
                      beepHeard = o.optBoolean("beepHeard", false),
                      shots = (0 until shots.length()).map { shots.getDouble(it) },
                  )
                } else null
            StageResultUi(
                name = o.getString("name"),
                result = result,
                clip = o.optString("clip", "").takeIf { it.isNotEmpty() }?.let(Uri::parse),
            )
          }
    } catch (e: Exception) {
      Log.w(TAG, "Couldn't read the stage list", e)
      emptyList()
    }
  }

  fun save(prefs: SharedPreferences, stages: List<StageResultUi>) {
    val array = JSONArray()
    // A stage still being timed is saved once its times are in.
    stages.filter { !it.analyzing }.take(MAX_STAGES).forEach { stage ->
      val o = JSONObject()
      o.put("name", stage.name)
      stage.clip?.let { o.put("clip", it.toString()) }
      stage.result?.let { r ->
        r.beepAt?.let { o.put("beepAt", it) }
        o.put("beepHeard", r.beepHeard)
        o.put("shots", JSONArray().apply { r.shots.forEach { put(it) } })
      }
      array.put(o)
    }
    prefs.edit().putString(KEY, array.toString()).apply()
  }
}
