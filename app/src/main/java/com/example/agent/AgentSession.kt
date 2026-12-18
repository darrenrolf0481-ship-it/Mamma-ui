package com.example.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.ui.CompanionViewModel
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private val activeMamaSessions = WeakHashMap<CompanionViewModel, MamaAgentSession>()

@Composable
internal fun rememberMamaAgentSession(vm: CompanionViewModel): MamaAgentSession {
    val context = LocalContext.current.applicationContext
    return remember(vm) {
        synchronized(activeMamaSessions) {
            activeMamaSessions.getOrPut(vm) {
                val created = MamaAgentSession(context, vm, vm.viewModelScope)
                vm.addCloseable(java.io.Closeable { created.disable("viewmodel_cleared") })
                created
            }
        }
    }
}

internal class MamaAgentSession(
    private val context: Context,
    private val vm: CompanionViewModel,
    private val scope: CoroutineScope,
    private val defaultTtlSeconds: Long = LocalAgentServer.DEFAULT_TTL_SECONDS
) {
    private var server by mutableStateOf<LocalAgentServer?>(null)
    private var running by mutableStateOf<Job?>(null)
    private var failed by mutableStateOf(false)
    var lastNotice by mutableStateOf("")
        private set
    var lastIncidentLogPath by mutableStateOf("")
        private set

    val breaker = AgentCircuitBreaker(
        onTrip = {
            val active = server
            vm.cancelActiveChatTurn()
            if (active != null) {
                val logPath = active.revokeAll("tripwire_auto_close", closeListener = false)
                scope.launch(Dispatchers.Main) {
                    lastIncidentLogPath = logPath
                    lastNotice = "Tripwire fired — gateway closed & review log saved"
                    disable("tripwire_auto_close", dumpLog = false)
                }
            }
        }
    )

    fun enable() {
        if (running != null) return
        failed = false
        lastNotice = ""
        breaker.reset()
        val incidentDir = File(context.filesDir, "gateway_incidents")
        running = scope.launch(Dispatchers.IO) {
            try {
                LocalAgentServer(
                    ttlSeconds = defaultTtlSeconds,
                    incidentDir = incidentDir,
                    onAutoShutdown = { reason, logPath ->
                        vm.cancelActiveChatTurn()
                        scope.launch(Dispatchers.Main) {
                            lastIncidentLogPath = logPath
                            lastNotice = reason
                            running = null
                            server = null
                        }
                    }
                ).use { listener ->
                    withContext(Dispatchers.Main) {
                        val workspace = AgentWorkspace(
                            backend = ViewModelMamaGatewayBackend(vm),
                            breaker = breaker,
                            onRevokeChatToken = { reason ->
                                val logPath = listener.revokeChatToken(reason)
                                scope.launch(Dispatchers.Main) {
                                    lastIncidentLogPath = logPath
                                    lastNotice = "Bridged chat_read token revoked (401)"
                                }
                                logPath
                            },
                            ttlRemainingProvider = { listener.ttlRemainingSeconds() },
                            lastIncidentLogProvider = { listener.lastIncidentLog.value }
                        )
                        listener.start(workspace::dispatch)
                        server = listener
                        awaitCancellation()
                    }
                }
            } catch (_: IOException) {
                withContext(Dispatchers.Main) {
                    failed = true
                    disable("socket_error", dumpLog = false)
                }
            }
        }
    }

    fun revokeChatTokenOnly(reason: String = "user_yanked_chat") {
        val active = server ?: return
        val logPath = active.revokeChatToken(reason)
        if (logPath.isNotBlank()) lastIncidentLogPath = logPath
        lastNotice = "Bridged chat_read token hard-revoked (401)"
        vm.cancelActiveChatTurn()
    }

    fun disable(reason: String = "user_revoked", dumpLog: Boolean = true) {
        val active = server
        if (active != null && dumpLog && !active.sessionRevoked) {
            val logPath = active.revokeAll(reason, closeListener = false)
            if (logPath.isNotBlank()) lastIncidentLogPath = logPath
        }
        running?.cancel()
        running = null
        active?.close()
        server = null
        vm.cancelActiveChatTurn()
    }

    private fun copyText(ctx: Context, label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    @Composable
    fun Panel() {
        val ctx = LocalContext.current
        val active = server
        val breakerState by breaker.state.collectAsStateWithLifecycle()
        val chatRevoked = active?.chatTokenRevoked?.collectAsStateWithLifecycle()?.value ?: false
        var ttlRemaining by remember(active) { mutableLongStateOf(active?.ttlRemainingSeconds() ?: 0L) }

        LaunchedEffect(active) {
            while (active != null) {
                ttlRemaining = active.ttlRemainingSeconds()
                delay(1000)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            border = BorderStroke(
                1.dp,
                if (active != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                else MaterialTheme.colorScheme.outlineVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            "Local Agent Gateway (MCP / Direct Channel)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (active != null) "ACTIVE" else "OFF",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = "Loopback 127.0.0.1, mutual HMAC-SHA256, manual kill switch (no auto-disconnect), and frequency-spike tripwire. Give chat_read to bridged agents (no shell, no settings, no deletes).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (active != null) {
                    val mins = ttlRemaining / 60
                    val secs = ttlRemaining % 60
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "127.0.0.1:${active.port}",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(
                                    Icons.Filled.Timer,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    if (ttlRemaining < 0L) {
                                        "Manual Kill • %d/%d".format(breakerState.turnsUsed, breakerState.maxTurns)
                                    } else {
                                        "TTL %02d:%02d • %d/%d".format(mins, secs, breakerState.turnsUsed, breakerState.maxTurns)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (chatRevoked) "Bridged Chat Token (REVOKED — 401)" else "Bridged Chat Token (chat_read)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (chatRevoked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                                if (!chatRevoked) {
                                    SelectionContainer {
                                        Text(
                                            active.chatToken,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                            if (!chatRevoked) {
                                IconButton(onClick = {
                                    copyText(ctx, "Mama Chat Token", "export MAMA_PORT=${active.port} MAMA_TOKEN=${active.chatToken}")
                                }) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = "Copy chat token",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        if (!chatRevoked) {
                            OutlinedButton(
                                onClick = { revokeChatTokenOnly("user_yanked_chat") },
                                modifier = Modifier.fillMaxWidth().testTag("mama_yank_chat_token")
                            ) {
                                Icon(Icons.Filled.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Yank Bridged Chat Token Only", color = MaterialTheme.colorScheme.error)
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Operator Admin Token (admin_cli — private)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                SelectionContainer {
                                    Text(
                                        active.adminToken,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            IconButton(onClick = {
                                copyText(ctx, "Mama Admin Token", "export MAMA_PORT=${active.port} MAMA_TOKEN=${active.adminToken}")
                            }) {
                                Icon(
                                    Icons.Filled.ContentCopy,
                                    contentDescription = "Copy admin token",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (lastNotice.isNotBlank()) {
                    Text(
                        text = buildString {
                            append(lastNotice)
                            if (lastIncidentLogPath.isNotBlank()) append(" (${File(lastIncidentLogPath).name})")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (failed) {
                    Text("Could not open local gateway socket.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                if (active == null) {
                    OutlinedButton(
                        onClick = { enable() },
                        modifier = Modifier.fillMaxWidth().testTag("mama_toggle_gateway")
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Enable Local Agent Gateway")
                    }
                } else {
                    Button(
                        onClick = { disable("user_revoked") },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().testTag("mama_toggle_gateway")
                    ) {
                        Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Revoke All & Disable Gateway")
                    }
                }
            }
        }

        GrokBotOfficeKeyInCard()
        }
    }
}
