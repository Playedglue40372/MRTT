package com.mrtt.client

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

private const val SINOK_API = "https://sub.sinokvpn.apruxdomain.online/api/v1/client/subscription"

data class SinokNode(
    val id: Int,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
)

data class SinokSubscription(
    val name: String,
    val devices: Int,
    val daysLeft: Int,
    val expiresAt: String,
    val nodes: List<SinokNode>,
    val mrttEnabled: Boolean,
    val mrttName: String,
    val mrttLink: String,
)

/** Простое хранилище: ключ, кэш подписки, положение тумблера. */
object SinokStore {
    private const val FILE = "sinok"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun key(context: Context): String =
        prefs(context).getString("key", "").orEmpty()

    fun setKey(context: Context, value: String) {
        prefs(context).edit().putString("key", value).apply()
    }

    fun cache(context: Context): String =
        prefs(context).getString("cache", "").orEmpty()

    fun setCache(context: Context, value: String) {
        prefs(context).edit().putString("cache", value).apply()
    }

    fun obhod(context: Context): Boolean =
        prefs(context).getBoolean("obhod", false)

    fun setObhod(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("obhod", value).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}

private fun parseSubscription(json: String): SinokSubscription {
    val root = JSONObject(json)
    val s = root.optJSONObject("subscription") ?: JSONObject()
    val nodesArray = root.optJSONArray("nodes") ?: JSONArray()
    val nodes = ArrayList<SinokNode>()
    for (i in 0 until nodesArray.length()) {
        val n = nodesArray.getJSONObject(i)
        nodes.add(
            SinokNode(
                id = n.optInt("id", i),
                name = n.optString("name", "Нода ${i + 1}"),
                protocol = n.optString("protocol", "vless"),
                host = n.optString("host", ""),
                port = n.optInt("port", 443),
            )
        )
    }
    val m = root.optJSONObject("mrtt") ?: JSONObject()
    return SinokSubscription(
        name = s.optString("name", "SinokVPN"),
        devices = s.optInt("devices", 0),
        daysLeft = s.optInt("days_left", 0),
        expiresAt = s.optString("expires_at", ""),
        nodes = nodes,
        mrttEnabled = m.optBoolean("enabled", false),
        mrttName = m.optString("name", "Обход белых списков"),
        mrttLink = m.optString("link", ""),
    )
}

private fun fetchSubscription(key: String): String {
    val url = URL(SINOK_API + "?key=" + URLEncoder.encode(key.trim(), "UTF-8"))
    val connection = (url.openConnection() as HttpsURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 25000
        requestMethod = "GET"
    }
    try {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code == 403) throw IOException("Ключ недействителен или истёк")
        if (code !in 200..299) throw IOException("Ошибка сервера ($code)")
        return body
    } finally {
        connection.disconnect()
    }
}

@Composable
fun SinokRoot() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var key by remember { mutableStateOf(SinokStore.key(context)) }
    var cache by remember { mutableStateOf(SinokStore.cache(context)) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun load(k: String) {
        if (k.isBlank()) return
        loading = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchSubscription(k) }
            }
            loading = false
            result.onSuccess {
                cache = it
                SinokStore.setCache(context, it)
            }.onFailure {
                error = it.message ?: "Ошибка сети"
            }
        }
    }

    LaunchedEffect(key) {
        if (key.isNotBlank()) load(key)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (key.isBlank()) {
            KeyScreen(
                loading = loading,
                error = error,
                onEnter = { candidate ->
                    SinokStore.setKey(context, candidate)
                    key = candidate
                },
            )
        } else {
            val sub = remember(cache) { runCatching { parseSubscription(cache) }.getOrNull() }
            HomeScreen(
                sub = sub,
                loading = loading,
                error = error,
                onRefresh = { load(key) },
                onLogout = {
                    SinokStore.clear(context)
                    key = ""
                    cache = ""
                },
            )
        }
    }
}

@Composable
private fun KeyScreen(
    loading: Boolean,
    error: String?,
    onEnter: (String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var text by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "SinokVPN",
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Введите ключ доступа",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.trim() },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("snk-xxxx-xxxx-xxxx-xxxx") },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.None,
            ),
            enabled = !checking,
        )
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                val candidate = text.trim()
                if (candidate.isEmpty()) return@Button
                checking = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { fetchSubscription(candidate) } }
                    checking = false
                    result.onSuccess {
                        SinokStore.setCache(context, it)
                        onEnter(candidate)
                    }.onFailure {
                        Toast.makeText(context, it.message ?: "Ошибка сети", Toast.LENGTH_LONG).show()
                    }
                }
            },
            enabled = text.isNotBlank() && !checking && !loading,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text(if (checking) "Проверяю…" else "Продолжить", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HomeScreen(
    sub: SinokSubscription?,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var obhod by remember { mutableStateOf(SinokStore.obhod(context)) }
    var showLogs by remember { mutableStateOf(false) }
    val running by TunnelManager.running.collectAsStateWithLifecycle()
    val isConnecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "SinokVPN",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onRefresh) { Text(if (loading) "…" else "Обновить") }
        }
        Spacer(Modifier.height(12.dp))

        if (sub == null) {
            Text(
                if (loading) "Загружаю подписку…" else (error ?: "Нет данных подписки"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            SubscriptionCard(sub)
            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Обход глушилок",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        if (obhod) "MRTT через VK Teams, без аккаунта" else "Обычные ноды",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = obhod,
                    onCheckedChange = { value ->
                        obhod = value
                        SinokStore.setObhod(context, value)
                    },
                )
            }
            Spacer(Modifier.height(14.dp))

            Text(
                "Ноды",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (sub.nodes.isEmpty()) {
                Text(
                    "Нод пока нет",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                sub.nodes.forEach { node ->
                    NodeRow(node = node, obhod = obhod, mrttName = sub.mrttName)
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    if (running) {
                        TunnelControl.stop(context)
                        return@Button
                    }
                    scope.launch {
                        if (obhod) {
                            val link = sub.mrttLink
                            if (link.isBlank()) {
                                Toast.makeText(
                                    context,
                                    "Ссылка MRTT не настроена на сервере",
                                    Toast.LENGTH_LONG,
                                ).show()
                                return@launch
                            }
                            val profile = LegacyMrttLink.importProfile(link)
                            if (profile == null) {
                                Toast.makeText(context, "Некорректная MRTT-ссылка", Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            val store = ProfilesStore(context)
                            store.saveProfile(profile)
                            store.applyProfile(context, profile.id)
                            runCatching { SettingsStore(context).saveDetailedLogs(true) }
                            MainActivity.currentActivity?.prepareVpnThen {
                                TunnelControl.startFromSavedSettings(context)
                            }
                        } else {
                            Toast.makeText(
                                context,
                                "Обычные ноды (VLESS) в этой сборке ещё не подключены — включи «Обход глушилок»",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
                enabled = !isConnecting,
                modifier = Modifier.fillMaxWidth().height(64.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (running) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                    contentColor = if (running) MaterialTheme.colorScheme.onError
                    else MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(
                    when {
                        isConnecting -> "Подключение…"
                        running -> "Отключить"
                        else -> "Подключить"
                    },
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(10.dp))
            val diag by TunnelManager.diagnostics.collectAsStateWithLifecycle()
            OutlinedButton(
                onClick = {
                    val started = TunnelManager.requestDiagnostics()
                    Toast.makeText(
                        context,
                        if (started) "Проверка запущена" else "Проверка начнётся при следующем подключении",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                enabled = running || diag.requested,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Проверить соединение", fontWeight = FontWeight.Bold)
            }


            if (!diag.isEmpty) {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0E0E0E))
                        .padding(12.dp),
                ) {
                    Text(
                        if (diag.running) "Проверка…" else "Проверка соединения",
                        color = Color(0xFFFFFFFF),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    diag.steps.forEach { step ->
                        val mark = when (step.state) {
                            DiagStepState.OK -> "✓"
                            DiagStepState.FAIL -> "✗"
                            DiagStepState.WARN -> "!"
                            DiagStepState.RUNNING -> "…"
                            DiagStepState.SKIP -> "–"
                        }
                        val color = when (step.state) {
                            DiagStepState.OK -> Color(0xFF66BB6A)
                            DiagStepState.FAIL -> Color(0xFFFF6B6B)
                            DiagStepState.WARN -> Color(0xFFFFB74D)
                            else -> Color(0xFFB0B0B0)
                        }
                        Text(
                            "$mark ${step.title}: ${step.text}",
                            color = color,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    diag.verdict?.let { v ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "ИТОГ: ${v.title} — ${v.text}",
                            color = when (v.severity) {
                                DiagSeverity.OK -> Color(0xFF66BB6A)
                                DiagSeverity.WARN -> Color(0xFFFFB74D)
                                DiagSeverity.ERROR -> Color(0xFFFF6B6B)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                        )
                        v.actions.forEach { a ->
                            Text("• $a", color = Color(0xFFB0B0B0), style = MaterialTheme.typography.bodySmall)
                        }
                        v.facts.forEach { (k, value) ->
                            Text("$k = $value", color = Color(0xFF9E9E9E), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { showLogs = !showLogs }) {
            Text(
                if (showLogs) "Скрыть логи" else "Логи",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showLogs) {
            val logs by TunnelManager.logs.collectAsStateWithLifecycle()
            val fatal by TunnelManager.lastFatalError.collectAsStateWithLifecycle()
            val statsText by TunnelManager.stats.collectAsStateWithLifecycle()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0E0E0E))
                    .padding(12.dp),
            ) {
                if (!fatal.isNullOrBlank()) {
                    Text(
                        "ОШИБКА: $fatal",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    "stats: $statsText",
                    color = Color(0xFF9E9E9E),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(6.dp))
                logs.takeLast(40).forEach { entry ->
                    Text(
                        entry.message,
                        color = if (entry.isError) Color(0xFFFF6B6B) else Color(0xFFB0B0B0),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        TextButton(onClick = onLogout) {
            Text("Сменить ключ", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SubscriptionCard(sub: SinokSubscription) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(20.dp),
            )
            .padding(18.dp),
    ) {
        Text(
            sub.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        SubscriptionTimer(sub.expiresAt)
        Spacer(Modifier.height(6.dp))
        Text(
            "Устройств: ${sub.devices}   ·   истекает ${sub.expiresAt.take(10)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SubscriptionTimer(expiresAt: String) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val target = remember(expiresAt) {
        runCatching {
            java.time.OffsetDateTime.parse(expiresAt).toInstant().toEpochMilli()
        }.getOrNull()
    }
    val text = if (target == null) {
        "Срок: —"
    } else {
        val left = target - now
        if (left <= 0) {
            "Подписка истекла"
        } else {
            val days = left / 86_400_000L
            val hours = (left % 86_400_000L) / 3_600_000L
            val minutes = (left % 3_600_000L) / 60_000L
            val seconds = (left % 60_000L) / 1000L
            String.format("Осталось: %d д. %02d:%02d:%02d", days, hours, minutes, seconds)
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = if (target != null && target - now <= 0) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun NodeRow(node: SinokNode, obhod: Boolean, mrttName: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(14.dp),
    ) {
        Column {
            Text(
                if (obhod) mrttName else node.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (obhod) "MRTT · VK Teams" else "${node.protocol.uppercase()} · ${node.host}:${node.port}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
