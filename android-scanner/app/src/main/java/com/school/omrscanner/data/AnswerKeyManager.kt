package com.school.omrscanner.data

import android.content.Context
import com.school.omrscanner.SettingsActivity
import com.school.omrscanner.auth.GoogleAuthProvider
import com.school.omrscanner.sync.OkHttpProvider
import com.school.omrscanner.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AnswerKeyManager: Manages offline caching, instant local grading,
 * and two-way sync of Answer Keys with Google Sheets Protected_Keys.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
object AnswerKeyManager {

    private const val PREFS_NAME = "pom_grade_prefs"

    data class GradeResult(
        val score: Double,
        val maxScore: Double,
        val hasKey: Boolean,
        val correctCount: Int,
        val totalQuestions: Int
    )

    data class RemoteKeyInfo(
        val examId: String,
        val key: String,
        val weights: String,
        val totalQuestions: Int
    )

    fun getAnswerKey(context: Context, examId: String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("answer_key_$examId", "")?.trim()?.uppercase() ?: ""
    }

    fun getAnswerWeights(context: Context, examId: String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("answer_weights_$examId", "")?.trim() ?: ""
    }

    fun saveAnswerKeyLocally(
        context: Context,
        examId: String,
        key: String,
        weights: String = ""
    ) {
        val cleanKey = key.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("answer_key_$examId", cleanKey)
            .putString("answer_weights_$examId", weights.trim())
            .apply()
    }

    fun gradeAnswers(
        context: Context,
        examId: String,
        answersRaw: String,
        fallbackTotalQ: Int
    ): GradeResult {
        val key = getAnswerKey(context, examId)
        val totalQ = if (key.isNotEmpty()) key.length else fallbackTotalQ

        if (key.isEmpty()) {
            return GradeResult(
                score = 0.0,
                maxScore = totalQ.toDouble(),
                hasKey = false,
                correctCount = 0,
                totalQuestions = totalQ
            )
        }

        val weightsRaw = getAnswerWeights(context, examId)
        val parsedWeights: List<Double>? = if (weightsRaw.isNotEmpty()) {
            val sanitized = weightsRaw.trim().trim('(', ')', '[', ']')
            val parts = sanitized.split(",").mapNotNull { it.trim().toDoubleOrNull() }
            if (parts.size == key.length && parts.all { it >= 0.0 }) parts else null
        } else {
            null
        }

        var score = 0.0
        var maxScore = 0.0
        var correctCount = 0

        for (i in key.indices) {
            val w = parsedWeights?.getOrNull(i) ?: 1.0
            maxScore += w
            if (i < answersRaw.length && answersRaw[i].uppercaseChar() == key[i].uppercaseChar()) {
                score += w
                correctCount++
            }
        }

        return GradeResult(
            score = score,
            maxScore = maxScore,
            hasKey = true,
            correctCount = correctCount,
            totalQuestions = key.length
        )
    }

    suspend fun fetchKeysFromServer(context: Context): Result<Map<String, RemoteKeyInfo>> =
        withContext(Dispatchers.IO) {
            try {
                val baseUrl = SettingsActivity.resolveBackendUrl(context)

                val separator = if (baseUrl.contains("?")) "&" else "?"
                val targetUrl = "${baseUrl}${separator}action=keys"

                val authProvider = GoogleAuthProvider(context)
                val token = authProvider.getCachedToken()
                    ?: if (authProvider.isUserSignedIn()) authProvider.fetchFreshAccessToken().getOrNull() else null

                val client = OkHttpClient.Builder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .connectTimeout(25, TimeUnit.SECONDS)
                    .readTimeout(25, TimeUnit.SECONDS)
                    .build()

                val reqBuilder = Request.Builder()
                    .url(targetUrl)
                    .get()
                    .header("Accept", "application/json")

                if (!token.isNullOrBlank()) {
                    reqBuilder.header("Authorization", "Bearer $token")
                }

                val response = client.newCall(reqBuilder.build()).execute()
                val bodyStr = response.body?.string() ?: ""

                if (!response.isSuccessful) {
                    AppLogger.w("Keys", "fetchKeysFromServer failed HTTP ${response.code}")
                    return@withContext Result.failure(IllegalStateException("HTTP ${response.code}"))
                }

                val json = JSONObject(bodyStr)
                if (!json.optBoolean("success", false) && json.optString("status") != "SUCCESS") {
                    val errMsg = json.optString("message", "Server returned error")
                    AppLogger.w("Keys", "fetchKeysFromServer API error: $errMsg")
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }

                val keysObj = json.optJSONObject("keys") ?: JSONObject()
                val resultMap = mutableMapOf<String, RemoteKeyInfo>()
                val iterator = keysObj.keys()

                while (iterator.hasNext()) {
                    val exId = iterator.next()
                    val item = keysObj.optJSONObject(exId) ?: continue
                    val keyStr = item.optString("key", "").trim().uppercase()
                    if (keyStr.isEmpty()) continue

                    val arr = item.optJSONArray("weights")
                    val weightsRaw = if (arr != null && arr.length() > 0) {
                        (0 until arr.length()).joinToString(",") { idx -> arr.opt(idx).toString() }
                    } else {
                        item.optString("weightsRaw", "").trim().trim('(', ')', '[', ']')
                    }
                    val totalQ = item.optInt("totalQuestions", keyStr.length)

                    saveAnswerKeyLocally(context, exId, keyStr, weightsRaw)
                    resultMap[exId] = RemoteKeyInfo(exId, keyStr, weightsRaw, totalQ)
                }

                AppLogger.i("Keys", "Fetched ${resultMap.size} answer key(s): ${resultMap.keys.joinToString(",")}")
                Result.success(resultMap)
            } catch (e: Exception) {
                AppLogger.e("Keys", "fetchKeysFromServer exception", e)
                Result.failure(e)
            }
        }

    suspend fun pushKeyToServer(
        context: Context,
        examId: String,
        key: String,
        weights: String = ""
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val cleanKey = key.trim().uppercase()
            val baseUrl = SettingsActivity.resolveBackendUrl(context)

            val authProvider = GoogleAuthProvider(context)
            if (authProvider.isUserSignedIn() && authProvider.getCachedToken() == null) {
                authProvider.fetchFreshAccessToken()
            }

            val client = OkHttpProvider.createClient(authProvider)
            val payloadJson = JSONObject().apply {
                put("action", "save_key")
                put("exam_id", examId.trim())
                put("key", cleanKey)
                put("weights", weights.trim())
            }.toString()

            val request = Request.Builder()
                .url(baseUrl)
                .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Content-Type", "application/json; charset=utf-8")
                .build()

            val response = client.newCall(request).execute()
            val bodyStr = response.body?.string() ?: ""

            if (!response.isSuccessful) {
                AppLogger.w("Keys", "pushKeyToServer($examId) failed HTTP ${response.code}")
                return@withContext Result.failure(IllegalStateException("HTTP ${response.code}"))
            }

            val json = JSONObject(bodyStr)
            if (json.optBoolean("success", false) || json.optString("status") == "SUCCESS") {
                AppLogger.i("Keys", "pushKeyToServer($examId, len=${cleanKey.length}) success")
                Result.success(true)
            } else {
                val msg = json.optString("message", "Unable to save key on Google Sheet")
                AppLogger.w("Keys", "pushKeyToServer($examId) error: $msg")
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            AppLogger.e("Keys", "pushKeyToServer($examId) exception", e)
            Result.failure(e)
        }
    }
}
