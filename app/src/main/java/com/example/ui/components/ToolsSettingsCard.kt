package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.ui.theme.EmeraldOk

/**
 * Switch-gated external tools card for Perplexity Web Search, GitHub Read-Only, and Optional HTTP MCP.
 * All switches start OFF by default; all keys/tokens are stored exclusively in EncryptedSharedPreferences.
 */
@Composable
fun ToolsSettingsCard(
    settings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var perplexityEnabled by rememberSaveable { mutableStateOf(settings.perplexityEnabled) }
    var perplexityApiKey by rememberSaveable { mutableStateOf(settings.perplexityApiKey) }
    var perplexityModel by rememberSaveable { mutableStateOf(settings.perplexityModel) }
    var showPerplexityKey by rememberSaveable { mutableStateOf(false) }

    var githubEnabled by rememberSaveable { mutableStateOf(settings.githubEnabled) }
    var githubPat by rememberSaveable { mutableStateOf(settings.githubPat) }
    var githubDefaultRepo by rememberSaveable { mutableStateOf(settings.githubDefaultRepo) }
    var showGithubPat by rememberSaveable { mutableStateOf(false) }

    var mcpEnabled by rememberSaveable { mutableStateOf(settings.mcpEnabled) }
    var mcpServerUrl by rememberSaveable { mutableStateOf(settings.mcpServerUrl) }
    var mcpBearerToken by rememberSaveable { mutableStateOf(settings.mcpBearerToken) }
    var showMcpToken by rememberSaveable { mutableStateOf(false) }

    var supermemoryEnabled by rememberSaveable { mutableStateOf(settings.supermemoryEnabled) }
    var supermemoryApiKey by rememberSaveable { mutableStateOf(settings.supermemoryApiKey) }
    var supermemoryContainerTag by rememberSaveable { mutableStateOf(settings.supermemoryContainerTag) }
    var showSupermemoryKey by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(settings) {
        perplexityEnabled = settings.perplexityEnabled
        perplexityApiKey = settings.perplexityApiKey
        perplexityModel = settings.perplexityModel
        githubEnabled = settings.githubEnabled
        githubPat = settings.githubPat
        githubDefaultRepo = settings.githubDefaultRepo
        mcpEnabled = settings.mcpEnabled
        mcpServerUrl = settings.mcpServerUrl
        mcpBearerToken = settings.mcpBearerToken
        supermemoryEnabled = settings.supermemoryEnabled
        supermemoryApiKey = settings.supermemoryApiKey
        supermemoryContainerTag = settings.supermemoryContainerTag
    }

    val githubRepoValidation = remember(githubDefaultRepo) {
        if (githubDefaultRepo.isBlank()) null else EndpointValidator.validateGitHubRepo(githubDefaultRepo)
    }
    val mcpUrlValidation = remember(mcpServerUrl, mcpEnabled) {
        if (mcpServerUrl.isBlank()) {
            if (mcpEnabled) UrlValidationResult.Invalid("Enter an HTTPS or 127.0.0.1 MCP URL.") else null
        } else {
            EndpointValidator.validateMcpEndpoint(mcpServerUrl)
        }
    }
    val supermemoryTagValidation = remember(supermemoryContainerTag) {
        if (supermemoryContainerTag.isBlank()) null else EndpointValidator.validateSupermemoryTag(supermemoryContainerTag)
    }

    val canSaveTools = (githubRepoValidation == null || githubRepoValidation is UrlValidationResult.Valid) &&
        (mcpUrlValidation == null || mcpUrlValidation is UrlValidationResult.Valid) &&
        (supermemoryTagValidation == null || supermemoryTagValidation is UrlValidationResult.Valid)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column {
                    Text(
                        text = stringResource(R.string.tools_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.tools_section_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 1. Perplexity Web Search (OFF by default)
            ToolToggleRow(
                title = stringResource(R.string.tool_perplexity_title),
                subtitle = stringResource(R.string.tool_perplexity_desc),
                checked = perplexityEnabled,
                switchTag = "tool_perplexity_switch",
                onCheckedChange = { perplexityEnabled = it },
            )
            OutlinedTextField(
                value = perplexityApiKey,
                onValueChange = { perplexityApiKey = it },
                label = { Text(stringResource(R.string.tool_perplexity_key_label)) },
                placeholder = { Text("pplx-… (Encrypted Keystore)") },
                singleLine = true,
                visualTransformation = if (showPerplexityKey) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                supportingText = {
                    Text("Keystore: ${DiagnosticRedactor.maskSecret(settings.perplexityApiKey)} • ${AppSettings.DEFAULT_PERPLEXITY_ENDPOINT}")
                },
                trailingIcon = {
                    IconButton(onClick = { showPerplexityKey = !showPerplexityKey }) {
                        Icon(
                            imageVector = if (showPerplexityKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.settings_toggle_secret_cd),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_perplexity_key_input"),
            )
            OutlinedTextField(
                value = perplexityModel,
                onValueChange = { perplexityModel = it },
                label = { Text(stringResource(R.string.tool_perplexity_model_label)) },
                placeholder = { Text(AppSettings.DEFAULT_PERPLEXITY_MODEL) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_perplexity_model_input"),
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. GitHub Read/Backup (OFF by default, https://api.github.com read-only)
            ToolToggleRow(
                title = stringResource(R.string.tool_github_title),
                subtitle = stringResource(R.string.tool_github_desc),
                checked = githubEnabled,
                switchTag = "tool_github_switch",
                onCheckedChange = { githubEnabled = it },
            )
            OutlinedTextField(
                value = githubPat,
                onValueChange = { githubPat = it },
                label = { Text(stringResource(R.string.tool_github_pat_label)) },
                placeholder = { Text("Optional PAT for private repos (Encrypted Keystore)") },
                singleLine = true,
                visualTransformation = if (showGithubPat) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                supportingText = {
                    Text("Keystore: ${DiagnosticRedactor.maskSecret(settings.githubPat)} • Read-only ${AppSettings.GITHUB_API_BASE_URL}")
                },
                trailingIcon = {
                    IconButton(onClick = { showGithubPat = !showGithubPat }) {
                        Icon(
                            imageVector = if (showGithubPat) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.settings_toggle_secret_cd),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_github_pat_input"),
            )
            OutlinedTextField(
                value = githubDefaultRepo,
                onValueChange = { githubDefaultRepo = it },
                label = { Text(stringResource(R.string.tool_github_repo_label)) },
                placeholder = { Text("owner/repo (optional)") },
                singleLine = true,
                isError = githubRepoValidation is UrlValidationResult.Invalid,
                supportingText = {
                    when (githubRepoValidation) {
                        is UrlValidationResult.Valid -> Text(
                            text = "Valid repository: ${githubRepoValidation.normalizedUrl}",
                            color = EmeraldOk,
                        )
                        is UrlValidationResult.Invalid -> Text(
                            text = githubRepoValidation.reason,
                            color = MaterialTheme.colorScheme.error,
                        )
                        null -> Text("Optional default repo for github_list_files & github_get_file.")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_github_repo_input"),
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 3. Optional MCP Server (OFF by default, HTTPS or 127.0.0.1 HTTP JSON-RPC only)
            ToolToggleRow(
                title = stringResource(R.string.tool_mcp_title),
                subtitle = stringResource(R.string.tool_mcp_desc),
                checked = mcpEnabled,
                switchTag = "tool_mcp_switch",
                onCheckedChange = { mcpEnabled = it },
            )
            OutlinedTextField(
                value = mcpServerUrl,
                onValueChange = { mcpServerUrl = it },
                label = { Text(stringResource(R.string.tool_mcp_url_label)) },
                placeholder = { Text("https://… or http://127.0.0.1:8765/mcp") },
                singleLine = true,
                isError = mcpUrlValidation is UrlValidationResult.Invalid,
                supportingText = {
                    when (mcpUrlValidation) {
                        is UrlValidationResult.Valid -> Text(
                            text = if (mcpUrlValidation.isLoopback) {
                                "Valid 127.0.0.1 HTTP JSON-RPC MCP endpoint"
                            } else {
                                "Valid HTTPS JSON-RPC MCP endpoint"
                            },
                            color = EmeraldOk,
                        )
                        is UrlValidationResult.Invalid -> Text(
                            text = mcpUrlValidation.reason,
                            color = MaterialTheme.colorScheme.error,
                        )
                        null -> Text("HTTP JSON-RPC tools/list & tools/call only (no stdio).")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_mcp_url_input"),
            )
            OutlinedTextField(
                value = mcpBearerToken,
                onValueChange = { mcpBearerToken = it },
                label = { Text(stringResource(R.string.tool_mcp_token_label)) },
                placeholder = { Text("Optional Bearer token (Encrypted Keystore)") },
                singleLine = true,
                visualTransformation = if (showMcpToken) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                supportingText = {
                    Text("Keystore: ${DiagnosticRedactor.maskSecret(settings.mcpBearerToken)}")
                },
                trailingIcon = {
                    IconButton(onClick = { showMcpToken = !showMcpToken }) {
                        Icon(
                            imageVector = if (showMcpToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.settings_toggle_secret_cd),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_mcp_token_input"),
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 4. Supermemory API (OFF by default, https://api.supermemory.ai only)
            ToolToggleRow(
                title = stringResource(R.string.tool_supermemory_title),
                subtitle = stringResource(R.string.tool_supermemory_desc),
                checked = supermemoryEnabled,
                switchTag = "tool_supermemory_switch",
                onCheckedChange = { supermemoryEnabled = it },
            )
            OutlinedTextField(
                value = supermemoryApiKey,
                onValueChange = { supermemoryApiKey = it },
                label = { Text(stringResource(R.string.tool_supermemory_key_label)) },
                placeholder = { Text("sm_… (Encrypted Keystore)") },
                singleLine = true,
                visualTransformation = if (showSupermemoryKey) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                supportingText = {
                    Text("Keystore: ${DiagnosticRedactor.maskSecret(settings.supermemoryApiKey)} • ${AppSettings.SUPERMEMORY_API_BASE_URL}")
                },
                trailingIcon = {
                    IconButton(onClick = { showSupermemoryKey = !showSupermemoryKey }) {
                        Icon(
                            imageVector = if (showSupermemoryKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.settings_toggle_secret_cd),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_supermemory_key_input"),
            )
            OutlinedTextField(
                value = supermemoryContainerTag,
                onValueChange = { supermemoryContainerTag = it },
                label = { Text(stringResource(R.string.tool_supermemory_tag_label)) },
                placeholder = { Text(AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG) },
                singleLine = true,
                isError = supermemoryTagValidation is UrlValidationResult.Invalid,
                supportingText = {
                    when (supermemoryTagValidation) {
                        is UrlValidationResult.Valid -> Text(
                            text = "Container tag: ${supermemoryTagValidation.normalizedUrl}",
                            color = EmeraldOk,
                        )
                        is UrlValidationResult.Invalid -> Text(
                            text = supermemoryTagValidation.reason,
                            color = MaterialTheme.colorScheme.error,
                        )
                        null -> Text("Optional namespace tag (defaults to '${AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG}').")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_supermemory_tag_input"),
            )

            Button(
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            perplexityEnabled = perplexityEnabled,
                            perplexityApiKey = perplexityApiKey.trim(),
                            perplexityModel = perplexityModel.trim().ifEmpty { AppSettings.DEFAULT_PERPLEXITY_MODEL },
                            githubEnabled = githubEnabled,
                            githubPat = githubPat.trim(),
                            githubDefaultRepo = githubDefaultRepo.trim(),
                            mcpEnabled = mcpEnabled,
                            mcpServerUrl = mcpServerUrl.trim(),
                            mcpBearerToken = mcpBearerToken.trim(),
                            supermemoryEnabled = supermemoryEnabled,
                            supermemoryApiKey = supermemoryApiKey.trim(),
                            supermemoryContainerTag = supermemoryContainerTag.trim()
                                .ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG },
                        )
                    )
                },
                enabled = canSaveTools,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tools_save_button"),
            ) {
                Text(stringResource(R.string.tools_save_button))
            }
        }
    }
}

@Composable
private fun ToolToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    switchTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTag),
        )
    }
}
