package app.dotledger.data

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Versioned authenticated envelope. No password or key is retained in preferences. */
object BackupCrypto {
    private val magic = "LDGRBK02".toByteArray(Charsets.US_ASCII)
    const val MAX_BYTES = 32 * 1024 * 1024
    private fun key(password:CharArray,salt:ByteArray):ByteArray {
        val spec=PBEKeySpec(password,salt,150000,256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }
    fun encrypt(plain:ByteArray,password:CharArray):ByteArray {
        require(password.size>=8) { "Use at least 8 characters" };require(plain.size<=MAX_BYTES)
        val random=SecureRandom();val salt=ByteArray(16).also(random::nextBytes);val iv=ByteArray(12).also(random::nextBytes)
        val k=key(password,salt)
        return try { val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(k,"AES"),GCMParameterSpec(128,iv));c.updateAAD(magic);magic+salt+iv+c.doFinal(plain) } finally { k.fill(0) }
    }
    fun decrypt(file:ByteArray,password:CharArray):ByteArray {
        require(file.size in 52..(MAX_BYTES+64) && file.copyOfRange(0,8).contentEquals(magic)) { "Not a Ledger encrypted backup" }
        val k=key(password,file.copyOfRange(8,24))
        return try { val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,SecretKeySpec(k,"AES"),GCMParameterSpec(128,file.copyOfRange(24,36)));c.updateAAD(magic);c.doFinal(file,36,file.size-36) } finally { k.fill(0) }
    }
}
