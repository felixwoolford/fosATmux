package dev.tmuxremote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec

internal object DeviceIdentity {
    private const val alias = "tmux-remote-ssh-v1"

    @Synchronized
    fun loadOrCreate(): SshIdentity {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val pair = if (store.containsAlias(alias)) {
            KeyPair(store.getCertificate(alias).publicKey, store.getKey(alias, null) as PrivateKey)
        } else {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build())
                generateKeyPair()
            }
        }
        return SshIdentity(pair)
    }
}
