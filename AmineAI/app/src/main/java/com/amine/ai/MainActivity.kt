package com.amine.ai

import android.app.Activity
import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ChatLine(val fromUser: Boolean, val text: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AmineAI() }
    }
}

/** User-enabled Accessibility helper. It never starts by itself and only acts after a user tap. */
class AmineAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }
    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    fun visibleText(): String {
        val root = rootInActiveWindow ?: return "لا توجد نافذة نشطة أو أن صلاحية الوصول غير مفعّلة."
        val out = StringBuilder()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || out.length > 7000) return
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            if (t.isNotBlank()) out.append(t).append('\n')
            else if (d.isNotBlank()) out.append(d).append('\n')
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        root.recycle()
        return out.toString().trim().ifBlank { "لم أجد نصاً مقروءاً في الشاشة الحالية." }
    }

    fun clickText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        fun find(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            val label = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).trim()
            if (label.contains(query, ignoreCase = true) && node.isVisibleToUser && node.isEnabled) {
                if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                var parent = node.parent
                while (parent != null) {
                    if (parent.isClickable) {
                        val ok = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        parent.recycle()
                        if (ok) return true
                    }
                    val next = parent.parent
                    parent.recycle()
                    parent = next
                }
            }
            for (i in 0 until node.childCount) if (find(node.getChild(i))) return true
            return false
        }
        val result = find(root)
        root.recycle()
        return result
    }

    fun captureScreen() {
        if (Build.VERSION.SDK_INT < 30) {
            onScreenshot?.invoke(null)
            return
        }
        takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val bmp = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    buffer.close()
                    onScreenshot?.invoke(bmp)
                }
                override fun onFailure(errorCode: Int) { onScreenshot?.invoke(null) }
            })
    }

    companion object {
        @Volatile var instance: AmineAccessibilityService? = null
        var onScreenshot: ((Bitmap?) -> Unit)? = null
    }
}

private suspend fun askAI(endpoint: String, model: String, key: String, history: List<ChatLine>): String =
    withContext(Dispatchers.IO) {
        val url = endpoint.trim().trimEnd('/')
        val fullUrl = if (url.endsWith("/chat/completions")) url else "$url/chat/completions"
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content",
            "You are Amine AI. Reply in the user's language, use clear Arabic or Algerian Arabic when appropriate."))
        history.takeLast(20).forEach { item ->
            messages.put(JSONObject().put("role", if (item.fromUser) "user" else "assistant").put("content", item.text))
        }
        val payload = JSONObject().put("model", model).put("messages", messages)
        val conn = URL(fullUrl).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20000
            conn.readTimeout = 45000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val result = stream.bufferedReader().use { it.readText() }
            if (status !in 200..299) throw IllegalStateException("HTTP $status: ${result.take(180)}")
            JSONObject(result).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
        } finally { conn.disconnect() }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmineAI() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("amine_ai", 0) }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "https://api.openai.com/v1") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "gpt-4o-mini") ?: "") }
    var key by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var screenText by remember { mutableStateOf("") }
    var clickTarget by remember { mutableStateOf("") }
    var screenshot by remember { mutableStateOf<Bitmap?>(null) }
    var showScreenshot by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        AmineAccessibilityService.onScreenshot = { bitmap -> screenshot = bitmap; showScreenshot = bitmap != null }
        onDispose { AmineAccessibilityService.onScreenshot = null }
    }
    val chat = remember { mutableStateListOf(ChatLine(false,
        "مرحباً! أنا Amine AI. يمكنك الكتابة أو استخدام الميكروفون. أضف مفتاح API من الإعدادات لتفعيل المحادثة الذكية.")) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            prompt = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: prompt
        }
    }

    fun send() {
        val q = prompt.trim()
        if (q.isEmpty() || loading) return
        prompt = ""
        chat.add(ChatLine(true, q))
        val l = q.lowercase()
        val localIntent = when {
            (l.contains("افتح") || l.contains("open")) && (l.contains("youtube") || l.contains("يوتيوب")) ->
                context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                    ?: Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://youtube.com"))
            (l.contains("افتح") || l.contains("open")) && (l.contains("chrome") || l.contains("كروم")) ->
                context.packageManager.getLaunchIntentForPackage("com.android.chrome")
                    ?: Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://google.com"))
            l.contains("settings") || l.contains("الإعدادات") -> Intent(android.provider.Settings.ACTION_SETTINGS)
            else -> null
        }
        if (localIntent != null) {
            try { context.startActivity(localIntent); chat.add(ChatLine(false, "تم إرسال أمر الفتح إلى Android.")) }
            catch (_: Exception) { chat.add(ChatLine(false, "تعذر فتح التطبيق.")) }
            return
        }
        if (key.isBlank()) {
            chat.add(ChatLine(false, "لتلقي إجابات ذكية، افتح الإعدادات وأضف مفتاح API من مزوّد متوافق. قد تكون الخدمة مدفوعة."))
            return
        }
        loading = true
        scope.launch {
            try { chat.add(ChatLine(false, askAI(endpoint, model, key, chat.toList()))) }
            catch (e: Exception) { chat.add(ChatLine(false, "فشل الاتصال: ${e.message ?: "خطأ غير معروف"}")) }
            finally { loading = false }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF77D7FF), background = Color(0xFF090D18), surface = Color(0xFF172236))) {
        Scaffold(containerColor = Color(0xFF090D18), topBar = {
            TopAppBar(title = { Column {
                Text("Amine AI", color = Color.White, fontWeight = FontWeight.Bold)
                Text("مساعدك الشخصي · 0.4", color = Color(0xFF9BAAC4), fontSize = 11.sp)
            } }, actions = { IconButton(onClick = { showSettings = true }) {
                Icon(Icons.Default.Settings, contentDescription = "الإعدادات", tint = Color.White)
            } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF10182A)))
        }, bottomBar = {
            Row(Modifier.fillMaxWidth().background(Color(0xFF10182A)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-DZ")
                    }
                    try { voice.launch(i) } catch (_: Exception) { chat.add(ChatLine(false, "التعرف على الصوت غير متاح.")) }
                }) { Icon(Icons.Default.Mic, contentDescription = "ميكروفون", tint = Color(0xFF77D7FF)) }
                OutlinedTextField(prompt, { prompt = it }, Modifier.weight(1f),
                    placeholder = { Text("اكتب أمراً أو سؤالاً...") }, singleLine = false,
                    shape = RoundedCornerShape(20.dp))
                IconButton(onClick = { send() }, enabled = !loading) {
                    if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Send, contentDescription = "إرسال", tint = Color(0xFF77D7FF))
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(82.dp).background(Color(0xFF17304A), CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(52.dp).background(Color(0xFF77D7FF), CircleShape))
                    }
                }
                Text("أنا جاهز لمساعدتك", color = Color(0xFFB8C7DD), modifier = Modifier.align(Alignment.CenterHorizontally).padding(8.dp))
                Surface(color = Color(0xFF172236), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("التحكم بالشاشة — يتطلب تفعيل خدمة إمكانية الوصول يدوياً", color = Color(0xFF77D7FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, modifier = Modifier.weight(1f)) { Text("تفعيل الصلاحية", fontSize = 11.sp) }
                            OutlinedButton(onClick = {
                                val service = AmineAccessibilityService.instance
                                screenText = service?.visibleText() ?: "فعّل خدمة Amine AI من إعدادات إمكانية الوصول أولاً."
                            }, modifier = Modifier.weight(1f)) { Text("قراءة الشاشة", fontSize = 11.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = {
                                val service = AmineAccessibilityService.instance
                                if (service == null) screenText = "فعّل خدمة Amine AI أولاً."
                                else service.captureScreen()
                            }, modifier = Modifier.weight(1f)) { Text("لقطة الشاشة", fontSize = 11.sp) }
                            OutlinedTextField(clickTarget, { clickTarget = it }, modifier = Modifier.weight(1f), label = { Text("نص العنصر") }, singleLine = true)
                        }
                        Button(onClick = {
                            val q = clickTarget.trim()
                            val service = AmineAccessibilityService.instance
                            screenText = when {
                                q.isBlank() -> "اكتب جزءاً من اسم الزر أو العنصر أولاً."
                                service == null -> "فعّل خدمة Amine AI أولاً."
                                service.clickText(q) -> "تم إرسال نقرة إلى العنصر المطابق: $q"
                                else -> "لم أجد عنصراً قابلاً للنقر بهذا النص: $q"
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("انقر على العنصر المكتوب") }
                        if (screenText.isNotBlank()) Text(screenText, color = Color(0xFFCDD8E8), fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(chat) { item ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (item.fromUser) Arrangement.End else Arrangement.Start) {
                            Surface(color = if (item.fromUser) Color(0xFF214A68) else Color(0xFF172236),
                                shape = RoundedCornerShape(17.dp), modifier = Modifier.widthIn(max = 310.dp)) {
                                Text(item.text, color = Color.White, modifier = Modifier.padding(12.dp), lineHeight = 21.sp)
                            }
                        }
                    }
                }
            }
        }
        if (showScreenshot && screenshot != null) Dialog(onDismissRequest = { showScreenshot = false }) {
            Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF10182A)) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("لقطة الشاشة الحالية", color = Color.White, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Image(bitmap = screenshot!!.asImageBitmap(), contentDescription = "لقطة شاشة الهاتف", modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp))
                    TextButton(onClick = { showScreenshot = false }) { Text("إغلاق") }
                }
            }
        }
        if (showSettings) AlertDialog(onDismissRequest = { showSettings = false },
            title = { Text("إعدادات AI") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(endpoint, { endpoint = it }, label = { Text("API Base URL") }, singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text("API Key") }, singleLine = true)
                Text("المفتاح محفوظ محلياً في إعدادات التطبيق. لا تشاركه. قد يفرض مزوّد الخدمة رسوماً.", fontSize = 11.sp, color = Color.Gray)
            } },
            confirmButton = { TextButton(onClick = {
                prefs.edit().putString("endpoint", endpoint.trim()).putString("model", model.trim()).putString("key", key.trim()).apply()
                showSettings = false
            }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("إلغاء") } })
    }
}
