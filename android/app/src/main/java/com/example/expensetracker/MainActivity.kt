package com.example.expensetracker

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import android.content.ComponentName
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class MainActivity : ComponentActivity() {
    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ExpenseScreen(smsPermission) } }
    }
}

@Composable
fun ExpenseScreen(smsPermission: androidx.activity.result.ActivityResultLauncher<String>) {
    val context = LocalContext.current
    var voiceResult by remember { mutableStateOf("") }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            val match = Regex("(?i)(?:spent|paid|bought|for)\\s*(?:rupees?\\s*|rs\\.?\\s*|₹\\s*)?([0-9]+(?:\\.[0-9]{1,2})?)").find(spoken)
            if (match != null) {
                amount = match.groupValues[1]
                merchant = spoken.replace(match.value, "").replace(Regex("(?i)\\b(on|for|at)\\b"), "").trim().ifBlank { "Voice expense" }
                voiceResult = "Voice entry recognised"
            } else { voiceResult = "Could not identify an amount. Try: spent 500 on mutton" }
        }
    }
    val prefs = remember { context.getSharedPreferences("expense", Context.MODE_PRIVATE) }
    var token by remember { mutableStateOf(prefs.getString("access_token", null)) }
    var email by remember { mutableStateOf("") }; var password by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }; var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Other") }; var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    val url = context.getString(R.string.supabase_url).trimEnd('/'); val key = context.getString(R.string.supabase_anon_key)
    suspend fun requestAuth(signUp: Boolean): String? = withContext(Dispatchers.IO) {
        try {
            val endpoint = if (signUp) "$url/auth/v1/signup" else "$url/auth/v1/token?grant_type=password"
            val c = (URL(endpoint).openConnection() as HttpURLConnection).apply { requestMethod="POST"; doOutput=true; connectTimeout=15000; readTimeout=15000; setRequestProperty("apikey",key); setRequestProperty("Content-Type","application/json") }
            c.outputStream.use { it.write(JSONObject().put("email",email).put("password",password).toString().toByteArray()) }
            val stream = if(c.responseCode in 200..299) c.inputStream else c.errorStream
            val text=stream.bufferedReader().readText(); c.disconnect()
            val obj=JSONObject(text); if(obj.has("access_token")) { prefs.edit().putString("refresh_token",obj.optString("refresh_token", "")).apply(); obj.getString("access_token") } else { message=obj.optString("msg",obj.optString("message",text.take(180))); null }
        } catch(e:Exception) { message=e.message ?: "Network error"; null }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("Expense Tracker", style=MaterialTheme.typography.headlineMedium)
        Text("Automatic payment capture · Cloud sync", color=MaterialTheme.colorScheme.secondary)
        if(token == null) {
            OutlinedTextField(email,{email=it},label={Text("Email")}, modifier=Modifier.fillMaxWidth())
            OutlinedTextField(password,{password=it},label={Text("Password")}, modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(enabled=!busy,onClick={scope.launch { busy=true; val t=requestAuth(false); if(t!=null){prefs.edit().putString("access_token",t).apply();token=t;message="Signed in"};busy=false }}) { Text("Sign in") }
                OutlinedButton(enabled=!busy,onClick={scope.launch { busy=true; val t=requestAuth(true); if(t!=null){prefs.edit().putString("access_token",t).apply();token=t;message="Account created"};busy=false }}) { Text("Sign up") }
            }
        } else {
            Text("Signed in. Transactions sync to your private cloud account.")
            Button(onClick={context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}, modifier=Modifier.fillMaxWidth()) { Text("Enable payment notification access") }
            OutlinedButton(onClick={smsPermission.launch(Manifest.permission.RECEIVE_SMS)}, modifier=Modifier.fillMaxWidth()) { Text("Enable bank SMS capture (optional)") }
            HorizontalDivider()
            Text("Add cash / manual expense", style=MaterialTheme.typography.titleMedium)
            OutlinedTextField(amount,{amount=it},label={Text("Amount in ₹")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(merchant,{merchant=it},label={Text("Where did you spend?")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(category,{category=it},label={Text("Category")},modifier=Modifier.fillMaxWidth())
            OutlinedButton(onClick={
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: spent 500 on mutton")
                }
                try { voiceLauncher.launch(intent) } catch (_: Exception) { voiceResult = "Speech recognition is not available on this device" }
            }, modifier=Modifier.fillMaxWidth()) { Text("Add by voice") }
            if (voiceResult.isNotBlank()) Text(voiceResult, color=MaterialTheme.colorScheme.secondary)
            Button(enabled=!busy,onClick={
                val value=amount.toDoubleOrNull()
                if(value==null || value<=0) { message="Enter a valid amount" } else {
                    busy=true; scope.launch { val ok=withContext(Dispatchers.IO){ postManual(context,value,merchant,category) }; message=if(ok) "Expense saved" else "Could not sync. Check internet and sign-in."; if(ok){amount="";merchant=""};busy=false }
                }
            },modifier=Modifier.fillMaxWidth()) { Text("Save expense") }
            OutlinedButton(onClick={prefs.edit().remove("access_token").apply();token=null},modifier=Modifier.fillMaxWidth()) { Text("Sign out") }
        }
        if(message.isNotBlank()) Text(message, color=MaterialTheme.colorScheme.primary)
        Text("Privacy: notification/SMS capture is optional. Only transaction alerts are sent; review your device permissions and captured entries.", style=MaterialTheme.typography.bodySmall)
    }
}

private fun postManual(context:Context, amount:Double, merchant:String, category:String):Boolean {
    return try {
        val prefs=context.getSharedPreferences("expense",Context.MODE_PRIVATE); val token=Capture.tokenFor(context) ?: return false
        val url=context.getString(R.string.supabase_url).trimEnd('/'); val key=context.getString(R.string.supabase_anon_key)
        val fp=MessageDigest.getInstance("SHA-256").digest("manual|$amount|${System.currentTimeMillis()}".toByteArray()).joinToString(""){ "%02x".format(it) }
        val body=JSONObject().put("amount",amount).put("merchant",merchant.ifBlank{"Cash expense"}).put("category",category.ifBlank{"Other"}).put("source","cash").put("note","Manual entry").put("occurred_at",java.time.Instant.now().toString()).put("fingerprint",fp).put("status","confirmed")
        val c=(URL("$url/rest/v1/transactions").openConnection() as HttpURLConnection).apply { requestMethod="POST";doOutput=true;connectTimeout=12000;readTimeout=12000;setRequestProperty("apikey",key);setRequestProperty("Authorization","Bearer $token");setRequestProperty("Content-Type","application/json");setRequestProperty("Prefer","return=minimal") }
        c.outputStream.use{it.write(body.toString().toByteArray())}; val ok=c.responseCode in 200..299;c.disconnect();ok
    } catch(_:Exception){false}
}
