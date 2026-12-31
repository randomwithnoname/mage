/*
 * Mage — OpenSSH signing identities.
 * Copyright (c) 2026 Nick Haghiri
 */

package dev.mage.age.store

import android.content.Context
import com.agepony.core.crypto.SHA256
import com.agepony.core.signing.MlDsa44Ed25519
import com.agepony.core.signing.SSHSig
import com.agepony.core.signing.SSHSigVerifier
import com.agepony.core.signing.SSHSigner
import com.agepony.core.ssh.OpenSSHPrivateKey
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

data class SigningIdentity(
    val id: String,
    val label: String,
    val keyType: String,
    val publicKeyWireB64: String,
    val publicKeyLine: String,
    val fingerprint: String,
    val createdAt: Long,
    val sealedIvB64: String,
    val sealedCtB64: String,
)

/**
 * OpenSSH signing keys are encrypted at rest with the same Android Keystore vault as Mage's
 * existing identities. Only public key material and display metadata are stored in clear text.
 */
class SigningIdentityStore(
    context: Context,
    private val vault: KeystoreVault,
) {
    private val json = JsonFileStore(context, "ssh-signing-identities.json")

    fun list(): List<SigningIdentity> = records(json.read())

    fun generateEd25519(label: String): SigningIdentity {
        val seed = ByteArray(32).also(SecureRandom()::nextBytes)
        val public = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
        return try {
            add(
                label = label,
                keyType = SSHSig.KEY_ED25519,
                publicWire = SSHSig.ed25519PublicWire(public),
                privateMaterial = encodeEd25519(seed, public),
                comment = label,
            )
        } finally {
            seed.fill(0)
            public.fill(0)
        }
    }

    /** Imports an OpenSSH private key, decrypting it with [passphrase] when required. */
    fun importOpenSsh(
        label: String,
        pem: String,
        passphrase: String?,
    ): SigningIdentity {
        require(pem.length <= MAX_PRIVATE_KEY_CHARS) { "OpenSSH private key is too large" }
        val parsed = OpenSSHPrivateKey.parse(pem, passphrase?.takeIf { it.isNotEmpty() })
        return try {
            val effectiveLabel = label.trim().ifEmpty { parsed.comment ?: "SSH key" }
            val (keyType, publicWire, privateMaterial, comment) =
                when (parsed) {
                    is OpenSSHPrivateKey.Ed25519 -> {
                        Quad(
                            SSHSig.KEY_ED25519,
                            SSHSig.ed25519PublicWire(parsed.publicKey),
                            encodeEd25519(parsed.privateKey, parsed.publicKey),
                            parsed.comment,
                        )
                    }

                    is OpenSSHPrivateKey.RSA -> {
                        require(
                            parsed.n.bitLength() in
                                SSHSigVerifier.RSA_MIN_MODULUS_BITS..SSHSigVerifier.RSA_MAX_MODULUS_BITS,
                        ) {
                            "RSA key size must be between ${SSHSigVerifier.RSA_MIN_MODULUS_BITS} and " +
                                "${SSHSigVerifier.RSA_MAX_MODULUS_BITS} bits"
                        }
                        require(
                            parsed.e >= BigInteger.valueOf(3) &&
                                parsed.e.testBit(0) &&
                                parsed.e < BigInteger.ONE.shiftLeft(32),
                        ) { "RSA key has an unacceptable public exponent" }
                        Quad(
                            SSHSig.KEY_RSA,
                            SSHSig.rsaPublicWire(parsed.e, parsed.n),
                            encodeRsa(parsed.n, parsed.e, parsed.d),
                            parsed.comment,
                        )
                    }

                    is OpenSSHPrivateKey.MlDsa44Ed25519 -> {
                        Quad(
                            SSHSig.KEY_MLDSA44_ED25519,
                            MlDsa44Ed25519.publicWire(parsed.publicKey),
                            encodeMlDsa(parsed.privateKey, parsed.publicKey),
                            parsed.comment,
                        )
                    }
                }
            add(effectiveLabel, keyType, publicWire, privateMaterial, comment ?: effectiveLabel)
        } finally {
            when (parsed) {
                is OpenSSHPrivateKey.Ed25519 -> {
                    parsed.privateKey.fill(0)
                    parsed.publicKey.fill(0)
                }

                is OpenSSHPrivateKey.MlDsa44Ed25519 -> {
                    parsed.privateKey.fill(0)
                    parsed.publicKey.fill(0)
                }

                is OpenSSHPrivateKey.RSA -> {
                    Unit
                }
            }
        }
    }

    fun delete(id: String) {
        json.update { toArray(records(it).filterNot { record -> record.id == id }) }
    }

    /** Sign a pre-hashed message so files of any size can be processed with bounded memory. */
    fun signHashed(
        identity: SigningIdentity,
        messageHash: ByteArray,
        namespace: String,
    ): String {
        val sealed =
            KeystoreVault.Sealed(
                Base64.getDecoder().decode(identity.sealedIvB64),
                Base64.getDecoder().decode(identity.sealedCtB64),
            )
        val privateMaterial = vault.open(sealed)
        return try {
            DataInputStream(ByteArrayInputStream(privateMaterial)).use { input ->
                when (input.readUTF()) {
                    TYPE_ED25519 -> {
                        val seed = readBytes(input, 32)
                        val public = readBytes(input, 32)
                        try {
                            SSHSigner.signEd25519Hashed(seed, public, messageHash, namespace)
                        } finally {
                            seed.fill(0)
                            public.fill(0)
                        }
                    }

                    TYPE_RSA -> {
                        val n = readBigInteger(input)
                        val e = readBigInteger(input)
                        val d = readBigInteger(input)
                        SSHSigner.signRsaSha512Hashed(n, e, d, messageHash, namespace)
                    }

                    TYPE_MLDSA44_ED25519 -> {
                        val seed = readBytes(input, MlDsa44Ed25519.PRIVATE_KEY_BYTES)
                        val public = readBytes(input, MlDsa44Ed25519.PUBLIC_KEY_BYTES)
                        try {
                            SSHSigner.signMlDsa44Ed25519Hashed(
                                seed,
                                public,
                                messageHash,
                                namespace,
                            )
                        } finally {
                            seed.fill(0)
                            public.fill(0)
                        }
                    }

                    else -> {
                        error("Stored SSH key has an unknown type")
                    }
                }.also {
                    check(input.available() == 0) { "Stored SSH key contains trailing data" }
                }
            }
        } finally {
            privateMaterial.fill(0)
        }
    }

    fun signText(
        identity: SigningIdentity,
        text: String,
        namespace: String,
    ): String =
        signHashed(
            identity,
            SSHSig.hashMessage(text.toByteArray(Charsets.UTF_8)),
            namespace,
        )

    companion object {
        const val DEFAULT_NAMESPACE = "file"
        private const val MAX_PRIVATE_KEY_CHARS = 1_000_000
        private const val TYPE_ED25519 = "ed25519"
        private const val TYPE_RSA = "rsa"
        private const val TYPE_MLDSA44_ED25519 = "mldsa44-ed25519"
        private const val MAX_FIELD_BYTES = 16 * 1024

        fun fingerprint(publicKeyWire: ByteArray): String =
            "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(SHA256.digest(publicKeyWire))

        private fun encodeEd25519(
            seed: ByteArray,
            public: ByteArray,
        ): ByteArray =
            encoded {
                writeUTF(TYPE_ED25519)
                writeBytes(seed)
                writeBytes(public)
            }

        private fun encodeRsa(
            n: BigInteger,
            e: BigInteger,
            d: BigInteger,
        ): ByteArray =
            encoded {
                writeUTF(TYPE_RSA)
                writeBigInteger(n)
                writeBigInteger(e)
                writeBigInteger(d)
            }

        private fun encodeMlDsa(
            private: ByteArray,
            public: ByteArray,
        ): ByteArray =
            encoded {
                writeUTF(TYPE_MLDSA44_ED25519)
                writeBytes(private)
                writeBytes(public)
            }

        private inline fun encoded(write: DataOutputStream.() -> Unit): ByteArray {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { stream -> write.invoke(stream) }
            return bytes.toByteArray()
        }

        private fun DataOutputStream.writeBytes(bytes: ByteArray) {
            writeInt(bytes.size)
            write(bytes)
        }

        private fun DataOutputStream.writeBigInteger(value: BigInteger) = writeBytes(value.toByteArray())

        private fun readBytes(
            input: DataInputStream,
            expectedSize: Int? = null,
        ): ByteArray {
            val size = input.readInt()
            require(size in 1..MAX_FIELD_BYTES) { "Invalid stored SSH key field length" }
            if (expectedSize != null) require(size == expectedSize) { "Invalid stored SSH key field size" }
            return ByteArray(size).also(input::readFully)
        }

        private fun readBigInteger(input: DataInputStream): BigInteger = BigInteger(readBytes(input))
    }

    private fun add(
        label: String,
        keyType: String,
        publicWire: ByteArray,
        privateMaterial: ByteArray,
        comment: String,
    ): SigningIdentity =
        try {
            val sealed = vault.seal(privateMaterial)
            val keyBase64 = Base64.getEncoder().encodeToString(publicWire)
            val safeComment = comment.replace('\n', ' ').replace('\r', ' ').trim()
            val keyLine = "$keyType $keyBase64" + if (safeComment.isEmpty()) "" else " $safeComment"
            val record =
                SigningIdentity(
                    id = UUID.randomUUID().toString(),
                    label = label.trim().ifEmpty { "SSH key" },
                    keyType = keyType,
                    publicKeyWireB64 = keyBase64,
                    publicKeyLine = keyLine,
                    fingerprint = fingerprint(publicWire),
                    createdAt = System.currentTimeMillis(),
                    sealedIvB64 = Base64.getEncoder().encodeToString(sealed.iv),
                    sealedCtB64 = Base64.getEncoder().encodeToString(sealed.ciphertext),
                )
            json.update { toArray(records(it) + record) }
            record
        } finally {
            privateMaterial.fill(0)
            publicWire.fill(0)
        }

    private fun records(array: JSONArray): List<SigningIdentity> = (0 until array.length()).map { fromJson(array.getJSONObject(it)) }

    private fun toArray(records: List<SigningIdentity>): JSONArray = JSONArray().apply { records.forEach { put(toJson(it)) } }

    private fun toJson(identity: SigningIdentity): JSONObject =
        JSONObject().apply {
            put("id", identity.id)
            put("label", identity.label)
            put("keyType", identity.keyType)
            put("publicKeyWireB64", identity.publicKeyWireB64)
            put("publicKeyLine", identity.publicKeyLine)
            put("fingerprint", identity.fingerprint)
            put("createdAt", identity.createdAt)
            put("iv", identity.sealedIvB64)
            put("ct", identity.sealedCtB64)
        }

    private fun fromJson(json: JSONObject): SigningIdentity =
        SigningIdentity(
            id = json.getString("id"),
            label = json.getString("label"),
            keyType = json.getString("keyType"),
            publicKeyWireB64 = json.getString("publicKeyWireB64"),
            publicKeyLine = json.getString("publicKeyLine"),
            fingerprint = json.getString("fingerprint"),
            createdAt = json.getLong("createdAt"),
            sealedIvB64 = json.getString("iv"),
            sealedCtB64 = json.getString("ct"),
        )

    private data class Quad(
        val type: String,
        val publicWire: ByteArray,
        val privateMaterial: ByteArray,
        val comment: String?,
    )
}
