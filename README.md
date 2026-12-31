# Mage SSH

Mage SSH is an Android app for creating and verifying detached OpenSSH SSHSIG signatures.
It keeps Mage's Compose UI, navigation, theme, and Android Keystore-backed vault, with the
signing and verification implementation adapted from
[AgePonyAndroid](https://github.com/norsehorse-dev/AgePonyAndroid).

## Features

- Sign files as detached `.sig` files and verify signatures against the original file.
- Sign and verify text using its exact UTF-8 bytes.
- Generate Ed25519 signing keys or import OpenSSH Ed25519, RSA, and
  `ssh-mldsa44-ed25519` private keys, including passphrase-protected keys.
- Seal private signing material in Android Keystore; public keys can be copied from the Keys tab.
- Stream file hashing so large files do not need to be loaded into memory.
- Interoperate with OpenSSH `ssh-keygen -Y sign` and `ssh-keygen -Y verify`.

Private keys are never exported by the app. Generated keys cannot be recovered if app data is lost;
keep a separate secure backup of imported keys.

The default signature namespace is `file`. The selected namespace is part of the signature and
must match during verification. A typical command-line verification is:

```sh
ssh-keygen -Y verify -n file -f allowed_signers -I signer-name -s message.sig < message
```

## Building

Requirements: JDK 17 and Android SDK 37.

```sh
git clone https://github.com/randomwithnoname/mage.git
cd mage
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

The Android debug APK is also uploaded as a GitHub Actions artifact after pushes to `master`.

## Implementation and license

Mage's original application structure and UI are licensed under Apache-2.0 or MIT, at your
option. OpenSSH SSHSIG signing, verification, and OpenSSH private-key parsing code is derived
from AgePonyAndroid and remains under Apache-2.0; see [NOTICE-AgePony](NOTICE-AgePony) and
[LICENSE-APACHE](LICENSE-APACHE). Other app code is distributed under either license as stated
in the repository license files.
