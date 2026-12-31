/*
 * Mage — OpenSSH signing screens.
 * Copyright (c) 2026 Nick Haghiri
 */

package dev.mage.age.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.agepony.core.signing.SSHSig
import com.agepony.core.signing.SSHSigVerifier
import dev.mage.age.AppContainer
import dev.mage.age.io.SafIO
import dev.mage.age.store.SigningIdentity
import dev.mage.age.store.SigningIdentityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Base64

@Composable
fun OpenSshSignScreen(
    container: AppContainer,
    unlock: suspend () -> Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var identities by remember { mutableStateOf<List<SigningIdentity>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var namespace by remember { mutableStateOf(SigningIdentityStore.DEFAULT_NAMESPACE) }
    var status by remember { mutableStateOf<OpStatus>(OpStatus.Idle) }
    var source by remember { mutableStateOf<Uri?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    suspend fun reload() {
        identities = withContext(Dispatchers.IO) { container.signingIdentities.list() }
        if (identities.none { it.id == selectedId }) selectedId = identities.firstOrNull()?.id
    }
    LaunchedEffect(Unit) { reload() }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) scope.launch { reload() }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val createSignature =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream"),
        ) { outputUri ->
            val inputUri = source
            val identity = identities.firstOrNull { it.id == selectedId }
            if (outputUri == null || inputUri == null || identity == null) return@rememberLauncherForActivityResult
            scope.launch {
                status = OpStatus.Working("Signing file…")
                try {
                    if (!unlock()) {
                        status = OpStatus.Error("Unlock cancelled")
                        return@launch
                    }
                    val namespaceValue = namespace.trim()
                    require(namespaceValue.isNotEmpty()) { "Enter an SSH signature namespace" }
                    withContext(Dispatchers.IO) {
                        val hash =
                            SafIO.openInput(context, inputUri).use {
                                SSHSig.hashStream(it, SSHSig.HASH_SHA512)
                            }
                        val signature =
                            container.signingIdentities.signHashed(
                                identity,
                                hash,
                                namespaceValue,
                            )
                        SafIO.openOutput(context, outputUri).use {
                            it.write(signature.toByteArray(Charsets.US_ASCII))
                        }
                    }
                    status = OpStatus.Success("Detached SSH signature saved")
                } catch (e: Exception) {
                    status = OpStatus.Error("Signing failed: ${e.message ?: e::class.java.simpleName}")
                }
            }
        }

    val chooseFile =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            source = uri
            val name = SafIO.displayName(context, uri)?.takeIf { it.isNotBlank() } ?: "signed-file"
            createSignature.launch("$name.sig")
        }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Create a detached signature") {
            Text(
                "Sign the file's exact bytes with an OpenSSH key. The file is streamed and the " +
                    "private key remains sealed in Android Keystore.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = namespace,
                onValueChange = { namespace = it },
                label = { Text("SSH namespace") },
                supportingText = { Text("Use the same namespace when verifying (default: file).") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (identities.isEmpty()) {
                Text("Add or generate a key in the Keys tab before signing.")
            } else {
                identities.forEach { identity ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedId == identity.id,
                            onClick = { selectedId = identity.id },
                        )
                        Column {
                            Text(identity.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${identity.keyType} · ${identity.fingerprint}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Button(
                onClick = { chooseFile.launch(arrayOf("*/*")) },
                enabled = selectedId != null && namespace.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Choose file and save .sig") }
        }
        StatusBanner(status)
    }
}

@Composable
fun OpenSshVerifyScreen(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var messageUri by remember { mutableStateOf<Uri?>(null) }
    var signatureUri by remember { mutableStateOf<Uri?>(null) }
    var messageName by remember { mutableStateOf<String?>(null) }
    var signatureName by remember { mutableStateOf<String?>(null) }
    var namespace by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<OpStatus>(OpStatus.Idle) }
    var result by remember { mutableStateOf<SSHSigVerifier.Result?>(null) }
    var trustedName by remember { mutableStateOf<String?>(null) }

    val chooseMessage =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            messageUri = uri
            messageName = uri?.let { SafIO.displayName(context, it) }
            result = null
        }
    val chooseSignature =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            signatureUri = uri
            signatureName = uri?.let { SafIO.displayName(context, it) }
            result = null
        }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Verify a detached signature") {
            Text(
                "Choose the original file and its SSHSIG .sig file. Verification checks the signature " +
                    "and identifies whether its public key matches a key stored in this app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { chooseMessage.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(messageName ?: "Choose original file") }
            OutlinedButton(
                onClick = { chooseSignature.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(signatureName ?: "Choose .sig file") }
            OutlinedTextField(
                value = namespace,
                onValueChange = {
                    namespace = it
                    result = null
                },
                label = { Text("Expected namespace (optional)") },
                supportingText = { Text("Leave blank to accept any namespace.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    val original = messageUri
                    val signature = signatureUri
                    if (original == null || signature == null) return@Button
                    scope.launch {
                        status = OpStatus.Working("Verifying signature…")
                        result = null
                        trustedName = null
                        try {
                            val identities =
                                withContext(Dispatchers.IO) {
                                    container.signingIdentities.list()
                                }
                            val verification =
                                withContext(Dispatchers.IO) {
                                    val signatureBytes =
                                        SafIO.openInput(context, signature).use {
                                            readBounded(it, SSHSigVerifier.MAX_SIGNATURE_BYTES)
                                        }
                                    SSHSigVerifier.verifyHashed(
                                        signatureBytes,
                                        expectedNamespace = namespace.trim().takeIf { it.isNotEmpty() },
                                    ) { hashAlgorithm ->
                                        require(hashAlgorithm == SSHSig.HASH_SHA512 || hashAlgorithm == SSHSig.HASH_SHA256) {
                                            "Unsupported SSHSIG hash algorithm: $hashAlgorithm"
                                        }
                                        SafIO.openInput(context, original).use {
                                            SSHSig.hashStream(it, hashAlgorithm)
                                        }
                                    }
                                }
                            result = verification
                            trustedName =
                                if (verification.valid) {
                                    val publicKey = Base64.getEncoder().encodeToString(verification.signerPublicWire)
                                    identities.firstOrNull { it.publicKeyWireB64 == publicKey }?.label
                                } else {
                                    null
                                }
                            status =
                                if (verification.valid) {
                                    OpStatus.Success(
                                        if (trustedName == null) {
                                            "Signature valid · signer is not in Keys"
                                        } else {
                                            "Signature valid · signer: $trustedName"
                                        },
                                    )
                                } else {
                                    OpStatus.Error(verification.reason ?: "Signature is invalid")
                                }
                        } catch (e: Exception) {
                            status = OpStatus.Error("Verification failed: ${e.message ?: e::class.java.simpleName}")
                        }
                    }
                },
                enabled = messageUri != null && signatureUri != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Verify") }
        }
        result?.let { verification ->
            SectionCard(if (verification.valid) "Valid signature" else "Invalid signature") {
                Text("Signer key: ${verification.keyType}")
                Text(
                    "Fingerprint: ${SigningIdentityStore.fingerprint(verification.signerPublicWire)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Text("Namespace: ${verification.namespace}")
                trustedName?.let { Text("Trusted key: $it") }
            }
        }
        StatusBanner(status)
    }
}

@Composable
fun OpenSshTextScreen(
    container: AppContainer,
    unlock: suspend () -> Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var identities by remember { mutableStateOf<List<SigningIdentity>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var signature by remember { mutableStateOf("") }
    var namespace by remember { mutableStateOf(SigningIdentityStore.DEFAULT_NAMESPACE) }
    var status by remember { mutableStateOf<OpStatus>(OpStatus.Idle) }
    val lifecycleOwner = LocalLifecycleOwner.current

    suspend fun reload() {
        identities = withContext(Dispatchers.IO) { container.signingIdentities.list() }
        if (identities.none { it.id == selectedId }) selectedId = identities.firstOrNull()?.id
    }
    LaunchedEffect(Unit) { reload() }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) scope.launch { reload() }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Sign or verify text") {
            Text(
                "The signature covers the exact UTF-8 text, including whitespace and line endings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Text to sign or verify") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = namespace,
                onValueChange = { namespace = it },
                label = { Text("SSH namespace") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (identities.isEmpty()) {
                Text("Add or generate a key in the Keys tab before signing text.")
            }
            identities.forEach { identity ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = selectedId == identity.id,
                        onClick = { selectedId = identity.id },
                    )
                    Text("${identity.label} · ${identity.keyType}")
                }
            }
            Button(
                onClick = {
                    val identity = identities.firstOrNull { it.id == selectedId }
                    if (identity == null || text.isEmpty()) {
                        status = OpStatus.Error("Choose a key and enter text to sign")
                        return@Button
                    }
                    scope.launch {
                        status = OpStatus.Working("Signing text…")
                        try {
                            if (!unlock()) {
                                status = OpStatus.Error("Unlock cancelled")
                                return@launch
                            }
                            val result =
                                withContext(Dispatchers.IO) {
                                    container.signingIdentities.signText(identity, text, namespace.trim())
                                }
                            signature = result
                            status = OpStatus.Success("Text signed")
                        } catch (e: Exception) {
                            status = OpStatus.Error("Signing failed: ${e.message ?: e::class.java.simpleName}")
                        }
                    }
                },
                enabled = selectedId != null && text.isNotEmpty() && namespace.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Sign text") }
            OutlinedTextField(
                value = signature,
                onValueChange = { signature = it },
                label = { Text("Armored SSH signature") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val clip = ClipData.newPlainText("SSH signature", signature)
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(clip)
                        status = OpStatus.Success("Signature copied")
                    },
                    enabled = signature.isNotBlank(),
                ) { Text("Copy signature") }
                Button(
                    onClick = {
                        scope.launch {
                            try {
                                val verification =
                                    withContext(Dispatchers.Default) {
                                        SSHSigVerifier.verify(
                                            signature.toByteArray(Charsets.US_ASCII),
                                            text.toByteArray(Charsets.UTF_8),
                                            expectedNamespace = namespace.trim().takeIf { it.isNotEmpty() },
                                        )
                                    }
                                status =
                                    if (verification.valid) {
                                        OpStatus.Success(
                                            "Signature valid · ${verification.keyType} · " +
                                                SigningIdentityStore.fingerprint(verification.signerPublicWire),
                                        )
                                    } else {
                                        OpStatus.Error(verification.reason ?: "Signature is invalid")
                                    }
                            } catch (e: Exception) {
                                status = OpStatus.Error("Verification failed: ${e.message ?: e::class.java.simpleName}")
                            }
                        }
                    },
                    enabled = text.isNotEmpty() && signature.isNotBlank(),
                ) { Text("Verify text") }
            }
        }
        StatusBanner(status)
    }
}

@Composable
fun OpenSshKeysScreen(
    container: AppContainer,
    unlock: suspend () -> Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var identities by remember { mutableStateOf<List<SigningIdentity>>(emptyList()) }
    var status by remember { mutableStateOf<OpStatus>(OpStatus.Idle) }
    var showImport by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SigningIdentity?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    suspend fun reload() {
        identities = withContext(Dispatchers.IO) { container.signingIdentities.list() }
    }
    LaunchedEffect(Unit) { reload() }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) scope.launch { reload() }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    scope.launch {
                        try {
                            if (!unlock()) {
                                status = OpStatus.Error("Unlock cancelled")
                                return@launch
                            }
                            withContext(Dispatchers.IO) {
                                container.ensureVaultKey()
                                container.signingIdentities.generateEd25519("Ed25519 key")
                            }
                            reload()
                            status = OpStatus.Success("Ed25519 key generated and sealed")
                        } catch (e: Exception) {
                            status = OpStatus.Error("Key generation failed: ${e.message ?: e::class.java.simpleName}")
                        }
                    }
                },
            ) { Text("Generate Ed25519") }
            OutlinedButton(onClick = { showImport = true }) { Text("Import OpenSSH key") }
        }

        SectionCard("Private key backup") {
            Text(
                "Private keys are not exported or backed up by Mage SSH. Generated keys cannot be " +
                    "recovered if app data is lost; keep a separate secure backup of imported keys.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (identities.isEmpty()) {
            SectionCard("No SSH signing keys") {
                Text(
                    "Generate an Ed25519 key or import an OpenSSH private key. Imported Ed25519, " +
                        "RSA, and ML-DSA-44/Ed25519 keys are supported.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        identities.forEach { identity ->
            SectionCard(identity.label) {
                Text(identity.keyType, style = MaterialTheme.typography.bodyMedium)
                Text(
                    identity.fingerprint,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    identity.publicKeyLine,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("SSH public key", identity.publicKeyLine))
                            status = OpStatus.Success("Public key copied")
                        },
                    ) { Text("Copy public key") }
                    TextButton(onClick = { pendingDelete = identity }) { Text("Delete") }
                }
            }
        }
        StatusBanner(status)
    }

    if (showImport) {
        ImportOpenSshKeyDialog(
            onDismiss = { showImport = false },
            onImport = { label, pem, passphrase ->
                showImport = false
                scope.launch {
                    status = OpStatus.Working("Importing OpenSSH key…")
                    try {
                        if (!unlock()) {
                            status = OpStatus.Error("Unlock cancelled")
                            return@launch
                        }
                        withContext(Dispatchers.IO) {
                            container.ensureVaultKey()
                            container.signingIdentities.importOpenSsh(label, pem, passphrase)
                        }
                        reload()
                        status = OpStatus.Success("OpenSSH key imported and sealed")
                    } catch (e: Exception) {
                        status = OpStatus.Error("Import failed: ${e.message ?: e::class.java.simpleName}")
                    }
                }
            },
        )
    }

    pendingDelete?.let { identity ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete ${identity.label}?") },
            text = { Text("This removes the private signing key from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        scope.launch {
                            try {
                                if (!unlock()) {
                                    status = OpStatus.Error("Unlock cancelled")
                                    return@launch
                                }
                                withContext(Dispatchers.IO) { container.signingIdentities.delete(identity.id) }
                                reload()
                                status = OpStatus.Success("Key deleted")
                            } catch (e: Exception) {
                                status = OpStatus.Error("Delete failed: ${e.message ?: e::class.java.simpleName}")
                            }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ImportOpenSshKeyDialog(
    onDismiss: () -> Unit,
    onImport: (String, String, String?) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var pem by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import OpenSSH private key") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Key label (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pem,
                    onValueChange = { pem = it },
                    label = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                    minLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Key passphrase (if encrypted)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onImport(label, pem, passphrase.takeIf { it.isNotEmpty() }) },
                enabled = pem.isNotBlank(),
            ) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun readBounded(
    input: java.io.InputStream,
    limit: Int,
): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) {
            val byte = input.read()
            if (byte < 0) break
            require(output.size() < limit) { "Signature exceeds the $limit-byte size limit" }
            output.write(byte)
            continue
        }
        require(output.size() + count <= limit) { "Signature exceeds the $limit-byte size limit" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
