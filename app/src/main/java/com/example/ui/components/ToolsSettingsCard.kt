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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.security.WebSearchProvider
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
    val drafts = androidx.lifecycle.viewmodel.compose.viewModel<com.example.ui.SettingsDrafts>()
    var perplexityEnabled by drafts.field("perplexityEnabled", settings.perplexityEnabled)
    var webSearchProviderWire by drafts.field("webSearchProvider", settings.webSearchProvider.wireName)
    val webSearchProvider = WebSearchProvider.fromWireOrDefault(webSearchProviderWire)
    var perplexityApiKey by drafts.field("perplexityApiKey", settings.perplexityApiKey)
    var perplexityModel by drafts.field("perplexityModel", settings.perplexityModel)
    var showPerplexityKey by rememberSaveable { mutableStateOf(false) }

    var githubEnabled by drafts.field("githubEnabled", settings.githubEnabled)
    var githubPat by drafts.field("githubPat", settings.githubPat)
    var githubDefaultRepo by drafts.field("githubDefaultRepo", settings.githubDefaultRepo)
    var showGithubPat by rememberSaveable { mutableStateOf(false) }

    var mcpEnabled by drafts.field("mcpEnabled", settings.mcpEnabled)
    var mcpServerUrl by drafts.field("mcpServerUrl", settings.mcpServerUrl)
    var mcpBearerToken by drafts.field("mcpBearerToken", settings.mcpBearerToken)
    var showMcpToken by rememberSaveable { mutableStateOf(false) }

    var supermemoryEnabled by drafts.field("supermemoryEnabled", settings.supermemoryEnabled)
    var supermemoryApiKey by drafts.field("supermemoryApiKey", settings.supermemoryApiKey)
    var supermemoryContainerTag by drafts.field("supermemoryContainerTag", settings.supermemoryContainerTag)
    var showSupermemoryKey by rememberSaveable { mutableStateOf(false) }

    var geminiNotebookToolsEnabled by drafts.field(
        "geminiNotebookToolsEnabled",
        settings.geminiNotebookToolsEnabled,
    )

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

    val persistedActiveTools = remember(settings) {
        buildList {
            if (settings.isWebSearchReady) add("web_search")
            if (settings.githubEnabled) {
                add("github_list_files")
                add("github_get_file")
            }
            if (settings.supermemoryEnabled && settings.supermemoryApiKey.isNotBlank()) {
                add("supermemory_search")
                add("supermemory_add")
            }
            if (settings.mcpEnabled &&
                EndpointValidator.validateMcpEndpoint(settings.mcpServerUrl) is UrlValidationResult.Valid
            ) {
                add("mcp_*")
            }
            if (settings.geminiNotebookToolsEnabled) {
                add("notebook_list")
                add("notebook_read")
                add("notebook_ask")
                add("notebook_save_note")
            }
        }
    }
    val hasUnsavedToolChanges = perplexityEnabled != settings.perplexityEnabled ||
        webSearchProvider != settings.webSearchProvider ||
        perplexityApiKey.trim() != settings.perplexityApiKey ||
        perplexityModel.trim().ifEmpty { AppSettings.DEFAULT_PERPLEXITY_MODEL } != settings.perplexityModel ||
        githubEnabled != settings.githubEnabled ||
        githubPat.trim() != settings.githubPat ||
        githubDefaultRepo.trim() != settings.githubDefaultRepo ||
        mcpEnabled != settings.mcpEnabled ||
        mcpServerUrl.trim() != settings.mcpServerUrl ||
        mcpBearerToken.trim() != settings.mcpBearerToken ||
        supermemoryEnabled != settings.supermemoryEnabled ||
        supermemoryApiKey.trim() != settings.supermemoryApiKey ||
        supermemoryContainerTag.trim().ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG } !=
            settings.supermemoryContainerTag ||
        geminiNotebookToolsEnabled != settings.geminiNotebookToolsEnabled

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

            // Live persisted status so Settings always reflects what is actually injected into chat turns
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tools_live_status_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (persistedActiveTools.isEmpty()) {
                            "Injected external tools: none"
                        } else {
                            "Injected external tools: ${persistedActiveTools.joinToString(", ")}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (persistedActiveTools.isEmpty()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            EmeraldOk
                        },
                    )
                    if (hasUnsavedToolChanges) {
                        Text(
                            text = "You have unsaved field edits below — tap Save Tools to apply them.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            // 1. Web Search (OFF by default — supports Free Web, OpenRouter Sonar, Perplexity /search & Agent)
            ToolToggleRow(
                title = stringResource(R.string.tool_perplexity_title),
                subtitle = stringResource(R.string.tool_perplexity_desc),
                checked = perplexityEnabled,
                switchTag = "tool_perplexity_switch",
                onCheckedChange = { enabled ->
                    perplexityEnabled = enabled
                    onSaveSettings(
                        settings.copy(
                            perplexityEnabled = enabled,
                            webSearchProvider = webSearchProvider,
                            perplexityApiKey = perplexityApiKey.trim(),
                            perplexityModel = perplexityModel.trim().ifEmpty { AppSettings.DEFAULT_PERPLEXITY_MODEL },
                        )
                    )
                },
            )
            Text(
                text = stringResource(R.string.tool_web_search_provider_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val providerRows = WebSearchProvider.entries.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                providerRows.forEach { rowProviders ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowProviders.forEach { option ->
                            FilterChip(
                                selected = webSearchProvider == option,
                                onClick = {
                                    webSearchProviderWire = option.wireName
                                    onSaveSettings(
                                        settings.copy(
                                            perplexityEnabled = perplexityEnabled,
                                            webSearchProvider = option,
                                            perplexityApiKey = perplexityApiKey.trim(),
                                            perplexityModel = perplexityModel.trim()
                                                .ifEmpty { AppSettings.DEFAULT_PERPLEXITY_MODEL },
                                        )
                                    )
                                },
                                label = { Text(option.shortLabel, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("tool_web_provider_${option.wireName}"),
                            )
                        }
                    }
                }
            }
            Text(
                text = when (webSearchProvider) {
                    WebSearchProvider.FREE_WEB ->
                        "No API key required — directly fetches public HTTPS links and searches DuckDuckGo."
                    WebSearchProvider.OPENROUTER_SONAR ->
                        "Routes web_search via OpenRouter (perplexity/sonar) using your saved LLM API key."
                    WebSearchProvider.PERPLEXITY_SEARCH ->
                        "Calls https://api.perplexity.ai/search (raw snippets; no Agent API paid-credit gate)."
                    WebSearchProvider.PERPLEXITY_AGENT ->
                        "Calls https://api.perplexity.ai/v1/responses (requires paid Perplexity API credits)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = when {
                    settings.isWebSearchReady -> {
                        val detail = when (settings.webSearchProvider) {
                            WebSearchProvider.FREE_WEB -> settings.webSearchProvider.displayLabel
                            WebSearchProvider.OPENROUTER_SONAR ->
                                "${settings.webSearchProvider.shortLabel} (${com.example.tools.PerplexityClient.resolveOpenRouterModel(settings.perplexityModel)})"
                            WebSearchProvider.PERPLEXITY_SEARCH -> settings.webSearchProvider.displayLabel
                            WebSearchProvider.PERPLEXITY_AGENT ->
                                "${settings.webSearchProvider.shortLabel} (${settings.perplexityModel})"
                        }
                        "Live in chat: web_search active — $detail"
                    }
                    settings.perplexityEnabled && settings.webSearchProvider == WebSearchProvider.OPENROUTER_SONAR ->
                        "Switch is ON, but no OpenRouter key is saved in LLM or Web Search settings yet."
                    settings.perplexityEnabled && settings.webSearchProvider.requiresPerplexityKey && settings.perplexityApiKey.isBlank() ->
                        "Switch is ON, but no Perplexity API key is saved — switch to Free Web / OpenRouter or save a key."
                    perplexityEnabled && !settings.perplexityEnabled ->
                        "Unsaved toggle — tap Save Tools below to inject web_search."
                    else ->
                        "Inactive — turn ON to inject web_search (${webSearchProvider.shortLabel})."
                },
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    settings.isWebSearchReady -> EmeraldOk
                    settings.perplexityEnabled || perplexityEnabled -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.testTag("tool_perplexity_live_status"),
            )
            if (webSearchProvider != WebSearchProvider.FREE_WEB) {
                OutlinedTextField(
                    value = perplexityApiKey,
                    onValueChange = { perplexityApiKey = it },
                    label = {
                        Text(
                            if (webSearchProvider == WebSearchProvider.OPENROUTER_SONAR) {
                                stringResource(R.string.tool_openrouter_key_optional_label)
                            } else {
                                stringResource(R.string.tool_perplexity_key_label)
                            }
                        )
                    },
                    placeholder = {
                        Text(
                            if (webSearchProvider == WebSearchProvider.OPENROUTER_SONAR) {
                                "Optional override (reuses saved LLM key)"
                            } else {
                                "pplx-… (Encrypted Keystore)"
                            }
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (showPerplexityKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    supportingText = {
                        val endpointHint = when (webSearchProvider) {
                            WebSearchProvider.OPENROUTER_SONAR -> AppSettings.OPENROUTER_CHAT_ENDPOINT
                            WebSearchProvider.PERPLEXITY_SEARCH -> AppSettings.PERPLEXITY_SEARCH_ENDPOINT
                            WebSearchProvider.PERPLEXITY_AGENT -> AppSettings.DEFAULT_PERPLEXITY_ENDPOINT
                            WebSearchProvider.FREE_WEB -> ""
                        }
                        val activeKeyMask = if (webSearchProvider == WebSearchProvider.OPENROUTER_SONAR &&
                            settings.perplexityApiKey.isBlank() &&
                            settings.llmApiKey.isNotBlank()
                        ) {
                            "Using LLM key (${DiagnosticRedactor.maskSecret(settings.llmApiKey)})"
                        } else {
                            "Keystore: ${DiagnosticRedactor.maskSecret(settings.perplexityApiKey)}"
                        }
                        Text("$activeKeyMask • $endpointHint")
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
            }
            if (webSearchProvider == WebSearchProvider.OPENROUTER_SONAR ||
                webSearchProvider == WebSearchProvider.PERPLEXITY_AGENT
            ) {
                OutlinedTextField(
                    value = perplexityModel,
                    onValueChange = { perplexityModel = it },
                    label = {
                        Text(
                            if (webSearchProvider == WebSearchProvider.OPENROUTER_SONAR) {
                                stringResource(R.string.tool_openrouter_model_label)
                            } else {
                                stringResource(R.string.tool_perplexity_model_label)
                            }
                        )
                    },
                    placeholder = {
                        Text(
                            if (webSearchProvider == WebSearchProvider.OPENROUTER_SONAR) {
                                AppSettings.DEFAULT_OPENROUTER_SEARCH_MODEL
                            } else {
                                AppSettings.DEFAULT_PERPLEXITY_MODEL
                            }
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tool_perplexity_model_input"),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. GitHub Read/Backup (OFF by default, https://api.github.com read-only)
            ToolToggleRow(
                title = stringResource(R.string.tool_github_title),
                subtitle = stringResource(R.string.tool_github_desc),
                checked = githubEnabled,
                switchTag = "tool_github_switch",
                onCheckedChange = { enabled ->
                    githubEnabled = enabled
                    if (!enabled || githubRepoValidation == null || githubRepoValidation is UrlValidationResult.Valid) {
                        onSaveSettings(
                            settings.copy(
                                githubEnabled = enabled,
                                githubPat = githubPat.trim(),
                                githubDefaultRepo = githubDefaultRepo.trim(),
                            )
                        )
                    }
                },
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
                onCheckedChange = { enabled ->
                    mcpEnabled = enabled
                    val urlValid = mcpServerUrl.isNotBlank() &&
                        EndpointValidator.validateMcpEndpoint(mcpServerUrl) is UrlValidationResult.Valid
                    if (!enabled || urlValid) {
                        onSaveSettings(
                            settings.copy(
                                mcpEnabled = enabled,
                                mcpServerUrl = mcpServerUrl.trim(),
                                mcpBearerToken = mcpBearerToken.trim(),
                            )
                        )
                    }
                },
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
                onCheckedChange = { enabled ->
                    supermemoryEnabled = enabled
                    if (!enabled || supermemoryTagValidation == null || supermemoryTagValidation is UrlValidationResult.Valid) {
                        onSaveSettings(
                            settings.copy(
                                supermemoryEnabled = enabled,
                                supermemoryApiKey = supermemoryApiKey.trim(),
                                supermemoryContainerTag = supermemoryContainerTag.trim()
                                    .ifEmpty { AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG },
                            )
                        )
                    }
                },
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
                            text = "Target: ${AppSettings.SUPERMEMORY_API_BASE_URL}/ns/${supermemoryTagValidation.normalizedUrl}/search (chunks, threshold 0.0)",
                            color = EmeraldOk,
                        )
                        is UrlValidationResult.Invalid -> Text(
                            text = supermemoryTagValidation.reason,
                            color = MaterialTheme.colorScheme.error,
                        )
                        null -> Text("Default isolated namespace: '${AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG}'.")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tool_supermemory_tag_input"),
            )
            if (supermemoryContainerTag.trim() != AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG) {
                TextButton(
                    onClick = { supermemoryContainerTag = AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG },
                    modifier = Modifier.testTag("tool_supermemory_reset_tag_button"),
                ) {
                    Text("Reset namespace to ${AppSettings.DEFAULT_SUPERMEMORY_CONTAINER_TAG}")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 5. Gemini Notebook Tools (OFF by default, powered by Firebase AI Logic)
            ToolToggleRow(
                title = stringResource(R.string.tool_gemini_notebook_title),
                subtitle = stringResource(R.string.tool_gemini_notebook_desc),
                checked = geminiNotebookToolsEnabled,
                switchTag = "tool_gemini_notebook_switch",
                onCheckedChange = { enabled ->
                    geminiNotebookToolsEnabled = enabled
                    onSaveSettings(
                        settings.copy(geminiNotebookToolsEnabled = enabled)
                    )
                },
            )
            Text(
                text = when {
                    settings.geminiNotebookToolsEnabled ->
                        "Live in chat: notebook_list, notebook_read, notebook_ask, notebook_save_note active via Gemini."
                    geminiNotebookToolsEnabled && !settings.geminiNotebookToolsEnabled ->
                        "Unsaved toggle — tap Save Tool Settings below."
                    else ->
                        "Inactive in chat (Notebooks still work directly in the Vault → Notebooks tab)."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (settings.geminiNotebookToolsEnabled) EmeraldOk else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("tool_gemini_notebook_live_status"),
            )

            Button(
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            perplexityEnabled = perplexityEnabled,
                            webSearchProvider = webSearchProvider,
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
                            geminiNotebookToolsEnabled = geminiNotebookToolsEnabled,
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
