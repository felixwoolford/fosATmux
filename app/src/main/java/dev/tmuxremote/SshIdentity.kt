package dev.tmuxremote

import com.jcraft.jsch.Identity
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPair
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.util.Base64

internal const val SSH_KEY_TYPE = "ecdsa-sha2-nistp256"

/** The private key is only used through JCA; its encoded bytes are never read. */
internal class SshIdentity(private val keyPair: KeyPair) : Identity {
    private val point = (keyPair.public as ECPublicKey).w
    private val blob = sshStrings(
        SSH_KEY_TYPE.encodeToByteArray(), "nistp256".encodeToByteArray(),
        byteArrayOf(4) + point.affineX.toByteArray().takeLast(32).padded() +
            point.affineY.toByteArray().takeLast(32).padded(),
    )

    val authorizedKey: String
        get() = "$SSH_KEY_TYPE ${Base64.getEncoder().encodeToString(blob)} tmux-remote-android"

    override fun getPublicKeyBlob(): ByteArray = blob.clone()
    override fun getAlgName(): String = SSH_KEY_TYPE
    override fun getName(): String = "tmux-remote-android"
    override fun isEncrypted(): Boolean = false
    override fun setPassphrase(passphrase: ByteArray?): Boolean = true
    override fun clear() = Unit
    override fun getSignature(data: ByteArray): ByteArray = getSignature(data, SSH_KEY_TYPE)!!
    override fun getSignature(data: ByteArray, alg: String): ByteArray? {
        if (alg != SSH_KEY_TYPE) return null
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(data)
            sign()
        }
        return sshStrings(SSH_KEY_TYPE.encodeToByteArray(), encodeEcdsa(der))
    }
}

private fun List<Byte>.padded(): ByteArray = ByteArray(32 - size) + toByteArray()

private fun sshStrings(vararg fields: ByteArray): ByteArray {
    val buffer = ByteArrayOutputStream()
    DataOutputStream(buffer).use { out ->
        for (field in fields) {
            out.writeInt(field.size)
            out.write(field)
        }
    }
    return buffer.toByteArray()
}

// P-256 DER signatures are shorter than 128 bytes, so their lengths fit in one byte.
private fun encodeEcdsa(der: ByteArray): ByteArray {
    require(der.size in 8..72 && der[0].toInt() == 0x30 && der[1].toInt() == der.size - 2)
    var offset = 2
    fun integer(): ByteArray {
        require(offset + 2 < der.size && der[offset++].toInt() == 0x02)
        val size = der[offset++].toInt()
        require(size in 1..33 && offset + size <= der.size)
        return der.copyOfRange(offset, offset + size).also {
            require(it[0] >= 0)
            offset += size
        }
    }
    val r = integer()
    val s = integer()
    require(offset == der.size)
    // Positive DER INTEGERs use the same sign padding as SSH mpint values.
    return sshStrings(r, s)
}
