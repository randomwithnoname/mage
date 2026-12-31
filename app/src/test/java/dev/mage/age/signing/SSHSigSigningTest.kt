package dev.mage.age.signing

import com.agepony.core.signing.SSHSig
import com.agepony.core.signing.SSHSigVerifier
import com.agepony.core.signing.SSHSigner
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.SecureRandom

class SSHSigSigningTest {
    @Test
    fun ed25519SignaturesRoundTripAndRejectChangedMessages() {
        val seed = ByteArray(32).also(SecureRandom()::nextBytes)
        val publicKey = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
        val message = "OpenSSH signatures cover the exact bytes".toByteArray()

        val signature = SSHSigner.signEd25519(seed, publicKey, message, namespace = "file")

        assertTrue(SSHSigVerifier.verify(signature.toByteArray(), message, "file").valid)
        assertFalse(
            SSHSigVerifier.verify(signature.toByteArray(), message + byteArrayOf(0), "file").valid,
        )
        assertFalse(SSHSigVerifier.verify(signature.toByteArray(), message, "git").valid)
        seed.fill(0)
        publicKey.fill(0)
    }

    @Test
    fun streamingHashMatchesInMemoryHash() {
        val message = ByteArray(160_000).also(SecureRandom()::nextBytes)

        val inMemory = SSHSig.hashMessage(message)
        val streamed = ByteArrayInputStream(message).use { SSHSig.hashStream(it) }

        assertTrue(inMemory.contentEquals(streamed))
    }
}
