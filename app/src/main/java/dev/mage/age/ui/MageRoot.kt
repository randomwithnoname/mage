/*
 * Mage SSH — OpenSSH signing and verification.
 * Copyright (c) 2026 Nick Haghiri
 */

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.mage.age.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.mage.age.AppContainer
import dev.mage.age.io.LaunchTarget
import dev.mage.age.ui.components.FloatingNavBar
import dev.mage.age.ui.components.GradientBackground
import dev.mage.age.ui.components.NavBarItem

private enum class Dest(
    val route: String,
    val label: String,
    val icon: ImageVector,
    // Set-once/rarely-visited destinations (Settings) live in the top-bar overflow menu instead of
    // competing for space in the bottom nav with the screens you actually switch between often.
    val inBottomNav: Boolean = true,
) {
    SIGN("sign", "Sign", Icons.Filled.Edit),
    VERIFY("verify", "Verify", Icons.Filled.LockOpen),
    TEXT("text", "Text", Icons.AutoMirrored.Filled.Message),
    KEYS("keys", "Keys", Icons.Filled.VpnKey),
    SETTINGS("settings", "Settings", Icons.Filled.Settings, inBottomNav = false),
}

/** Switches tabs, preserving each tab's own back stack/scroll state (bottom nav + Settings menu item). */
private fun NavHostController.navigateTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun MageRoot(
    container: AppContainer,
    initialTarget: LaunchTarget,
    unlock: suspend () -> Boolean,
) {
    val navController = rememberNavController()
    var showAbout by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    // innerPadding under-reserves space for this floating bar in practice; measure it directly.
    var navBarHeight by remember { mutableStateOf(0.dp) }

    val start =
        when {
            initialTarget.sharedText != null -> Dest.TEXT
            initialTarget.importRecipient != null -> Dest.KEYS
            initialTarget.destination == LaunchTarget.Destination.DECRYPT -> Dest.VERIFY
            else -> Dest.SIGN
        }

    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination
    val currentDest =
        Dest.entries.firstOrNull { dest ->
            current?.hierarchy?.any { it.route == dest.route } == true
        } ?: start

    if (showAbout) AboutDialog(onDismiss = { showAbout = false })

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(currentDest.label) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                actions = {
                    IconButton(onClick = { showOverflow = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "About Mage SSH")
                    }
                    DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                        DropdownMenuItem(
                            text = { Text("Settings") },
                            leadingIcon = {
                                Icon(Icons.Filled.Settings, contentDescription = null)
                            },
                            onClick = {
                                showOverflow = false
                                navController.navigateTab(Dest.SETTINGS.route)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("About Mage SSH") },
                            leadingIcon = {
                                Icon(Icons.Filled.Info, contentDescription = null)
                            },
                            onClick = {
                                showOverflow = false
                                showAbout = true
                            },
                        )
                    }
                },
            )
        },
        bottomBar = {
            FloatingNavBar(
                items =
                    Dest.entries.filter { it.inBottomNav }.map { dest ->
                        NavBarItem(
                            label = dest.label,
                            icon = dest.icon,
                            selected = dest == currentDest,
                            onClick = { navController.navigateTab(dest.route) },
                        )
                    },
                modifier =
                    Modifier.onGloballyPositioned {
                        navBarHeight = with(density) { it.size.height.toDp() }
                    },
            )
        },
    ) { innerPadding ->
        GradientBackground(
            modifier = Modifier.fillMaxSize(),
            enabled = container.theme.backgroundGradient,
        ) {
            NavHost(
                navController = navController,
                startDestination = start.route,
                modifier =
                    Modifier
                        .padding(innerPadding)
                        .padding(bottom = (navBarHeight - innerPadding.calculateBottomPadding()).coerceAtLeast(0.dp)),
            ) {
                composable(Dest.SIGN.route) {
                    OpenSshSignScreen(container = container, unlock = unlock)
                }
                composable(Dest.VERIFY.route) {
                    OpenSshVerifyScreen(container = container)
                }
                composable(Dest.TEXT.route) {
                    OpenSshTextScreen(container = container, unlock = unlock)
                }
                composable(Dest.KEYS.route) {
                    OpenSshKeysScreen(container = container, unlock = unlock)
                }
                composable(Dest.SETTINGS.route) {
                    SettingsScreen(container = container)
                }
            }
        }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val version =
        remember {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: ""
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mage SSH") },
        text = {
            Text(
                "OpenSSH signing and verification for files and text.\n\n" +
                    "Private keys are sealed in this device's Android Keystore." +
                    if (version.isNotEmpty()) "\n\nVersion $version" else "",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
