package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.smart_subs_test_keys_title
import nuvio.composeapp.generated.resources.smart_subs_test_keys_desc
import nuvio.composeapp.generated.resources.smart_subs_testing_keys
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.player.SmartSubtitleSettingsStore
import com.nuvio.app.features.player.SmartSubtitleUiConfig
import com.nuvio.app.features.usenet.UsenetRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.compose_settings_page_debrid
import nuvio.composeapp.generated.resources.compose_settings_page_mdblist_ratings
import nuvio.composeapp.generated.resources.compose_settings_page_tmdb_enrichment
import nuvio.composeapp.generated.resources.compose_settings_page_usenet
import nuvio.composeapp.generated.resources.settings_integrations_debrid_description
import nuvio.composeapp.generated.resources.settings_integrations_mdblist_description
import nuvio.composeapp.generated.resources.settings_integrations_section_title
import nuvio.composeapp.generated.resources.settings_integrations_tmdb_description
import nuvio.composeapp.generated.resources.settings_integrations_usenet_description
import nuvio.composeapp.generated.resources.smart_dpi_clear_desc
import nuvio.composeapp.generated.resources.smart_dpi_clear_title
import nuvio.composeapp.generated.resources.smart_dpi_section_title
import nuvio.composeapp.generated.resources.smart_subs_ads_desc
import nuvio.composeapp.generated.resources.smart_subs_ads_title
import nuvio.composeapp.generated.resources.smart_subs_ai_desc
import nuvio.composeapp.generated.resources.smart_subs_ai_title
import nuvio.composeapp.generated.resources.smart_subs_configured
import nuvio.composeapp.generated.resources.smart_subs_deepseek_key
import nuvio.composeapp.generated.resources.smart_subs_enable_desc
import nuvio.composeapp.generated.resources.smart_subs_enable_title
import nuvio.composeapp.generated.resources.smart_subs_hi_desc
import nuvio.composeapp.generated.resources.smart_subs_hi_title
import nuvio.composeapp.generated.resources.smart_subs_not_set
import nuvio.composeapp.generated.resources.smart_subs_opensubtitles_key
import nuvio.composeapp.generated.resources.smart_subs_opensubtitles_pass
import nuvio.composeapp.generated.resources.smart_subs_opensubtitles_user
import nuvio.composeapp.generated.resources.smart_subs_rtl_desc
import nuvio.composeapp.generated.resources.smart_subs_rtl_title
import nuvio.composeapp.generated.resources.smart_subs_section_title
import nuvio.composeapp.generated.resources.smart_subs_subdl_key
import nuvio.composeapp.generated.resources.smart_subs_subsource_key
import org.jetbrains.compose.resources.stringResource

private enum class SmartSubKeyField {
    SUBDL,
    SUBSOURCE,
    OPENSUBTITLES_KEY,
    OPENSUBTITLES_USER,
    OPENSUBTITLES_PASS,
    DEEPSEEK,
}

internal fun LazyListScope.integrationsContent(
    isTablet: Boolean,
    onTmdbClick: () -> Unit,
    onMdbListClick: () -> Unit,
    onDebridClick: () -> Unit,
    onUsenetClick: () -> Unit,
) {
    item {
        SettingsSection(
            title = stringResource(Res.string.settings_integrations_section_title),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_tmdb_enrichment),
                    description = stringResource(Res.string.settings_integrations_tmdb_description),
                    iconPainter = integrationLogoPainter(IntegrationLogo.Tmdb),
                    isTablet = isTablet,
                    onClick = onTmdbClick,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_mdblist_ratings),
                    description = stringResource(Res.string.settings_integrations_mdblist_description),
                    iconPainter = integrationLogoPainter(IntegrationLogo.MdbList),
                    isTablet = isTablet,
                    onClick = onMdbListClick,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_page_debrid),
                    description = stringResource(Res.string.settings_integrations_debrid_description),
                    isTablet = isTablet,
                    onClick = onDebridClick,
                )
                if (UsenetRepository.isSupported) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.compose_settings_page_usenet),
                        description = stringResource(Res.string.settings_integrations_usenet_description),
                        isTablet = isTablet,
                        onClick = onUsenetClick,
                    )
                }
            }
        }
    }

    item {
        val smartConfig by SmartSubtitleSettingsStore.config.collectAsStateWithLifecycle()
        var editingField by remember { mutableStateOf<SmartSubKeyField?>(null) }
        var draftValue by remember { mutableStateOf("") }
        var dpiLearnedCount by remember { mutableIntStateOf(SmartSubtitleSettingsStore.smartDpiLearnedCount()) }
        var apiKeyTestSummary by remember { mutableStateOf<String?>(null) }
        var isTestingKeys by remember { mutableStateOf(false) }
        val testScope = rememberCoroutineScope()

        val notSetLabel = stringResource(Res.string.smart_subs_not_set)
        val configuredLabel = stringResource(Res.string.smart_subs_configured)

        fun statusFor(value: String, mask: Boolean = true): String {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) return notSetLabel
            return if (mask && trimmed.length > 6) {
                "$configuredLabel (${trimmed.take(3)}…${trimmed.takeLast(3)})"
            } else {
                "$configuredLabel ($trimmed)"
            }
        }

        SettingsSection(
            title = stringResource(Res.string.smart_subs_section_title),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.smart_subs_enable_title),
                    description = stringResource(Res.string.smart_subs_enable_desc),
                    checked = smartConfig.enabled,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        SmartSubtitleSettingsStore.update { it.copy(enabled = enabled) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.smart_subs_rtl_title),
                    description = stringResource(Res.string.smart_subs_rtl_desc),
                    checked = smartConfig.rtlRleEnabled,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        SmartSubtitleSettingsStore.update { it.copy(rtlRleEnabled = enabled) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.smart_subs_ads_title),
                    description = stringResource(Res.string.smart_subs_ads_desc),
                    checked = smartConfig.removeAds,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        SmartSubtitleSettingsStore.update { it.copy(removeAds = enabled) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.smart_subs_hi_title),
                    description = stringResource(Res.string.smart_subs_hi_desc),
                    checked = smartConfig.removeHi,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        SmartSubtitleSettingsStore.update { it.copy(removeHi = enabled) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.smart_subs_ai_title),
                    description = stringResource(Res.string.smart_subs_ai_desc),
                    checked = smartConfig.aiTranslateEnabled,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        SmartSubtitleSettingsStore.update { it.copy(aiTranslateEnabled = enabled) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_subdl_key),
                    description = statusFor(smartConfig.subdlApiKey),
                    isTablet = isTablet,
                    onClick = {
                        draftValue = smartConfig.subdlApiKey
                        editingField = SmartSubKeyField.SUBDL
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_subsource_key),
                    description = statusFor(smartConfig.subsourceApiKey),
                    isTablet = isTablet,
                    onClick = {
                        draftValue = smartConfig.subsourceApiKey
                        editingField = SmartSubKeyField.SUBSOURCE
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_opensubtitles_key),
                    description = statusFor(smartConfig.openSubtitlesApiKey),
                    isTablet = isTablet,
                    onClick = {
                        draftValue = smartConfig.openSubtitlesApiKey
                        editingField = SmartSubKeyField.OPENSUBTITLES_KEY
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_opensubtitles_user),
                    description = statusFor(smartConfig.openSubtitlesUser, mask = false),
                    isTablet = isTablet,
                    onClick = {
                        draftValue = smartConfig.openSubtitlesUser
                        editingField = SmartSubKeyField.OPENSUBTITLES_USER
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_opensubtitles_pass),
                    description = statusFor(smartConfig.openSubtitlesPass),
                    isTablet = isTablet,
                    onClick = {
                        draftValue = smartConfig.openSubtitlesPass
                        editingField = SmartSubKeyField.OPENSUBTITLES_PASS
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_deepseek_key),
                    description = statusFor(smartConfig.deepSeekApiKey),
                    isTablet = isTablet,
                    onClick = {
                        draftValue = smartConfig.deepSeekApiKey
                        editingField = SmartSubKeyField.DEEPSEEK
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                val defaultTestDesc = stringResource(Res.string.smart_subs_test_keys_desc)
                val testingLabel = stringResource(Res.string.smart_subs_testing_keys)
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_subs_test_keys_title),
                    description = when {
                        isTestingKeys -> testingLabel
                        apiKeyTestSummary != null -> apiKeyTestSummary!!
                        else -> defaultTestDesc
                    },
                    isTablet = isTablet,
                    onClick = {
                        if (!isTestingKeys) {
                            isTestingKeys = true
                            testScope.launch {
                                val res = runCatching { SmartSubtitleSettingsStore.testApiKeys() }.getOrElse { emptyMap() }
                                apiKeyTestSummary = if (res.isEmpty()) {
                                    defaultTestDesc
                                } else {
                                    "SubDL: ${res["subdl"]} • SubSource: ${res["subsource"]} • OpenSub: ${res["opensubtitles"]} • DeepSeek: ${res["deepseek"]}"
                                }
                                isTestingKeys = false
                            }
                        }
                    },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.smart_dpi_section_title),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_dpi_clear_title),
                    description = stringResource(Res.string.smart_dpi_clear_desc, dpiLearnedCount),
                    isTablet = isTablet,
                    onClick = {
                        SmartSubtitleSettingsStore.clearSmartDpiLearned()
                        dpiLearnedCount = SmartSubtitleSettingsStore.smartDpiLearnedCount()
                    },
                )
            }
        }

        editingField?.let { field ->
            val dialogTitle = when (field) {
                SmartSubKeyField.SUBDL -> stringResource(Res.string.smart_subs_subdl_key)
                SmartSubKeyField.SUBSOURCE -> stringResource(Res.string.smart_subs_subsource_key)
                SmartSubKeyField.OPENSUBTITLES_KEY -> stringResource(Res.string.smart_subs_opensubtitles_key)
                SmartSubKeyField.OPENSUBTITLES_USER -> stringResource(Res.string.smart_subs_opensubtitles_user)
                SmartSubKeyField.OPENSUBTITLES_PASS -> stringResource(Res.string.smart_subs_opensubtitles_pass)
                SmartSubKeyField.DEEPSEEK -> stringResource(Res.string.smart_subs_deepseek_key)
            }
            AlertDialog(
                onDismissRequest = { editingField = null },
                title = { Text(text = dialogTitle) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = draftValue,
                            onValueChange = { draftValue = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val trimmed = draftValue.trim()
                            SmartSubtitleSettingsStore.update { cfg ->
                                when (field) {
                                    SmartSubKeyField.SUBDL -> cfg.copy(subdlApiKey = trimmed)
                                    SmartSubKeyField.SUBSOURCE -> cfg.copy(subsourceApiKey = trimmed)
                                    SmartSubKeyField.OPENSUBTITLES_KEY -> cfg.copy(openSubtitlesApiKey = trimmed)
                                    SmartSubKeyField.OPENSUBTITLES_USER -> cfg.copy(openSubtitlesUser = trimmed)
                                    SmartSubKeyField.OPENSUBTITLES_PASS -> cfg.copy(openSubtitlesPass = trimmed)
                                    SmartSubKeyField.DEEPSEEK -> cfg.copy(deepSeekApiKey = trimmed)
                                }
                            }
                            editingField = null
                        },
                    ) {
                        Text(text = stringResource(Res.string.action_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { editingField = null }) {
                        Text(text = stringResource(Res.string.action_cancel))
                    }
                },
            )
        }
    }
}
