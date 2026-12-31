/*
 * Mage SSH — OpenSSH signing and verification.
 * Copyright (c) 2026 Nick Haghiri
 */

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.mage.age.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mage.age.AppContainer
import dev.mage.age.store.BiometricGate
import dev.mage.age.store.ThemeMode
import dev.mage.age.ui.components.SegmentedButtonGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// A small curated set of accent seeds. Each drives the whole palette through schemeFromSeed.
private val accentOptions =
    listOf(
        "Indigo" to 0xFF2E4BA6.toInt(),
        "Teal" to 0xFF1E7D74.toInt(),
        "Violet" to 0xFF6750A4.toInt(),
        "Rose" to 0xFFB3324F.toInt(),
        "Amber" to 0xFFB26A00.toInt(),
        "Forest" to 0xFF2E6B3F.toInt(),
    )

@Composable
fun SettingsScreen(
    container: AppContainer,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = container.theme

    var biometricLock by remember { mutableStateOf(container.settings.biometricLock) }
    var identityCount by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<OpStatus>(OpStatus.Idle) }
    var confirmReset by remember { mutableStateOf(false) }
    // True when the vault key was invalidated by a biometric-enrollment change: seal/open fail forever
    // until the key is regenerated, so we surface a dedicated reset affordance below.
    var vaultInvalidated by remember { mutableStateOf(false) }
    var confirmKeyReset by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current

    suspend fun refreshCount() {
        identityCount = withContext(Dispatchers.IO) {
            container.identities.list().size + container.signingIdentities.list().size
        }
    }
    LaunchedEffect(Unit) {
        refreshCount()
        vaultInvalidated = withContext(Dispatchers.IO) { container.vault.isInvalidated() }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) scope.launch { refreshCount() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val biometricAvailable = BiometricGate.canAuthenticate(context)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Appearance") {
            Text("Theme", style = MaterialTheme.typography.bodyMedium)
            SegmentedButtonGroup(
                options = listOf("System", "Light", "Dark"),
                selectedIndex =
                    when (theme.themeMode) {
                        ThemeMode.SYSTEM -> 0
                        ThemeMode.LIGHT -> 1
                        ThemeMode.DARK -> 2
                    },
                onSelect = {
                    theme.themeMode =
                        when (it) {
                            0 -> ThemeMode.SYSTEM
                            1 -> ThemeMode.LIGHT
                            else -> ThemeMode.DARK
                        }
                },
            )

            val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val dynamicActive = theme.dynamicColor && theme.accentSeed == null
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = theme.dynamicColor,
                    enabled = dynamicSupported && theme.accentSeed == null,
                    onCheckedChange = { theme.dynamicColor = it },
                    modifier =
                        Modifier.semantics {
                            stateDescription = if (theme.dynamicColor) "On" else "Off"
                        },
                )
                Column {
                    Text("Material You colours")
                    Text(
                        when {
                            !dynamicSupported -> "Needs Android 12 or newer"
                            theme.accentSeed != null -> "Off while a custom accent is chosen"
                            dynamicActive -> "Colours follow your wallpaper"
                            else -> "Use a colour drawn from your wallpaper"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = theme.backgroundGradient,
                    onCheckedChange = { theme.backgroundGradient = it },
                    modifier =
                        Modifier.semantics {
                            stateDescription = if (theme.backgroundGradient) "On" else "Off"
                        },
                )
                Column {
                    Text("Background gradient")
                    Text(
                        "A soft accent wash behind each screen. Off uses a flat background.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text("Accent colour", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                accentOptions.forEach { (name, argb) ->
                    AccentSwatch(
                        color = Color(argb),
                        label = name,
                        selected = theme.accentSeed == argb,
                        onClick = { theme.accentSeed = argb },
                    )
                }
            }
            TextButton(
                enabled = theme.accentSeed != null,
                onClick = { theme.accentSeed = null },
            ) { Text("Use default colours") }
        }

        if (vaultInvalidated) {
            SectionCard("Vault key locked out") {
                Text(
                    "This device's biometric enrollment changed, so Android invalidated the key that " +
                        "protects your saved signing keys. Resetting the vault removes those keys from " +
                        "this device; import your OpenSSH private keys again afterward.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { confirmKeyReset = true }) { Text("Reset vault key") }
            }
        }

        SectionCard("Security") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = biometricLock,
                    enabled = identityCount == 0 && biometricAvailable,
                    onCheckedChange = { value ->
                        scope.launch {
                            try {
                                refreshCount()
                                if (identityCount > 0) {
                                    status = OpStatus.Error("Delete all stored keys before changing the vault lock")
                                    return@launch
                                }
                                biometricLock = value
                                container.settings.biometricLock = value
                                withContext(Dispatchers.IO) {
                                    container.vault.deleteKey()
                                    container.ensureVaultKey()
                                }
                            } catch (e: Exception) {
                                status = OpStatus.Error("Could not change vault lock: ${e.message ?: e::class.java.simpleName}")
                            }
                        }
                    },
                    modifier =
                        Modifier.semantics {
                            stateDescription = if (biometricLock) "On" else "Off"
                        },
                )
                Column {
                    Text("Biometric lock")
                    Text(
                        when {
                            !biometricAvailable -> "No biometric or device PIN enrolled on this device"
                            identityCount > 0 -> "Locked while keys are stored — remove all keys to change"
                            else -> "Require fingerprint, face, or PIN to use your keys"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        SectionCard("Vault") {
            Text("$identityCount stored ${if (identityCount == 1) "key" else "keys"}")
            TextButton(onClick = { confirmReset = true }) { Text("Delete all stored keys") }
        }

        SectionCard("About") {
            Text("Mage SSH", style = MaterialTheme.typography.titleMedium)
            Text(versionName(context), style = MaterialTheme.typography.bodySmall)
            Text(
                "OpenSSH signing and verification for files and text. SSHSIG signing and " +
                    "verification are based on AgePonyAndroid.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        StatusBanner(status)
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset vault?") },
            text = {
                Text(
                    "This permanently deletes all stored signing keys and the device key that protects " +
                        "them. Re-import your OpenSSH private keys to use them again. This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            container.identities.list().forEach { container.identities.delete(it.id) }
                            container.signingIdentities.list().forEach {
                                container.signingIdentities.delete(it.id)
                            }
                            container.vault.deleteKey()
                            container.ensureVaultKey()
                        }
                        identityCount = 0
                        vaultInvalidated = false
                        status = OpStatus.Success("Vault reset")
                    }
                }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }

    if (confirmKeyReset) {
        AlertDialog(
            onDismissRequest = { confirmKeyReset = false },
            title = { Text("Reset vault key?") },
            text = {
                Text(
                    "This generates a fresh vault key and removes the keys sealed under the invalidated " +
                        "one. Re-import your OpenSSH private keys afterward. This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmKeyReset = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            container.identities.list().forEach { container.identities.delete(it.id) }
                            container.signingIdentities.list().forEach {
                                container.signingIdentities.delete(it.id)
                            }
                            container.vault.deleteKey()
                            container.ensureVaultKey()
                        }
                        vaultInvalidated = false
                        refreshCount()
                        status = OpStatus.Success("Vault key reset — import your OpenSSH keys again")
                    }
                }) { Text("Reset key") }
            },
            dismissButton = { TextButton(onClick = { confirmKeyReset = false }) { Text("Cancel") } },
        )
    }

}

/** A round accent-colour chip. The 48dp box is the tap target; the inner 36dp circle is the swatch. */
@Composable
private fun AccentSwatch(
    color: Color,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .clickable(onClick = onClick)
                .semantics {
                    contentDescription = "$label accent colour"
                    stateDescription = if (selected) "Selected" else "Not selected"
                },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .background(color, CircleShape)
                    .border(
                        width = if (selected) 3.dp else 1.dp,
                        color =
                            if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        shape = CircleShape,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                // Pick a check tint that contrasts with the swatch.
                val tint = if (color.luminance() < 0.5f) Color.White else Color.Black
                Icon(Icons.Filled.Check, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private fun versionName(context: android.content.Context): String =
    runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "Version ${info.versionName}"
    }.getOrDefault("Version 0.1.0")
