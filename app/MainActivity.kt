package com.aalsi.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var tts: TextToSpeech
    private lateinit var output: TextView
    private var popup: TextView? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = getSharedPreferences("aalsi", MODE_PRIVATE)
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts.language = Locale("hi", "IN") }

        val key = EditText(this).apply {
            hint = "Gemini API Key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("key", ""))
        }
        val model = EditText(this).apply {
            hint = "Model"
            setText(prefs.getString("model", "gemini-3.5-flash-lite"))
        }
        output = TextView(this).apply { textSize = 18f }

        fun button(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { action() }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(40, 40, 40, 40)
            addView(key)
            addView(model)
            addView(button("सेव करें") {
                prefs.edit().putString("key", key.text.toString().trim())
                    .putString("model", model.text.toString().trim()).apply()
                Toast.makeText(context, "सेव हो गया", Toast.LENGTH_SHORT).show()
            })
            addView(button("पॉपअप परमिशन दें") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(button("🎤 बोलिए") { listen() })
            addView(output)
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun listen() {
        tts.stop()
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        try {
            startActivityForResult(i, 1)
        } catch (e: Exception) {
            output.text = "Speech recognition नहीं मिला। Google ऐप इंस्टॉल/चालू करें।"
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        val q = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (request == 1 && result == RESULT_OK && q != null) ask(q)
    }

    private fun ask(question: String) {
        val prefs = getSharedPreferences("aalsi", MODE_PRIVATE)
        val key = prefs.getString("key", "") ?: ""
        val model = prefs.getString("model", "gemini-3.5-flash-lite")
        if (key.isEmpty()) { output.text = "पहले API Key डालकर सेव करें।"; return }
        output.text = "आप: $question\n\nसोच रहा हूँ..."
        thread {
            val answer = try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                val c = url.openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000
                c.readTimeout = 60000
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("x-goog-api-key", key)
                fun parts(t: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", t)))
                val body = JSONObject()
                    .put("system_instruction", parts("तुम आलसी नाम के असिस्टेंट हो। छोटा, सादा हिंदी जवाब दो, बिना markdown के।"))
                    .put("contents", JSONArray().put(parts(question)))
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                if (c.responseCode == 200) {
                    val p = JSONObject(c.inputStream.bufferedReader().readText())
                        .getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    (0 until p.length()).joinToString("") { p.getJSONObject(it).optString("text") }
                } else {
                    "Error ${c.responseCode}: " + c.errorStream?.bufferedReader()?.readText()?.take(300)
                }
            } catch (e: Exception) {
                "गड़बड़: ${e.message}"
            }
            main.post {
                if (!isDestroyed) {
                    output.text = "आप: $question\n\n$answer"
                    showPopup(answer)
                    tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "a")
                }
            }
        }
    }

    private fun showPopup(text: String) {
        if (!Settings.canDrawOverlays(this)) return
        hidePopup()
        val view = TextView(applicationContext).apply {
            this.text = "🤖 " + text.take(400) + "\n\n(बंद करने के लिए छुएँ)"
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(35, 35, 50))
            setPadding(36, 36, 36, 36)
            setOnClickListener { hidePopup() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP; y = 100 }
        (applicationContext.getSystemService(WINDOW_SERVICE) as WindowManager).addView(view, params)
        popup = view
    }

    private fun hidePopup() {
        popup?.let { (applicationContext.getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        popup = null
    }

    override fun onDestroy() {
        hidePopup()
        tts.shutdown()
        super.onDestroy()
    }
}
