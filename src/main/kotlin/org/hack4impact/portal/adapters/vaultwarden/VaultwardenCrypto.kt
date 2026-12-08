package org.hack4impact.portal.adapters.vaultwarden

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

class SymmetricKey(val bytes: ByteArray) {
	init { require(bytes.size == 64) { "a Bitwarden symmetric key is 64 bytes, not ${bytes.size}" } }
	val enc: ByteArray get() = bytes.copyOfRange(0, 32)
	val mac: ByteArray get() = bytes.copyOfRange(32, 64)
}

object VaultwardenCrypto {
	private val random = SecureRandom()
	private val b64 = Base64.getDecoder()
	private val b64e = Base64.getEncoder()

	fun masterKey(password: String, email: String, iterations: Int): ByteArray {
		val spec = PBEKeySpec(password.toCharArray(), email.trim().lowercase().toByteArray(), iterations, 256)
		return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
	}

	fun stretch(masterKey: ByteArray) = SymmetricKey(hkdfExpand(masterKey, "enc") + hkdfExpand(masterKey, "mac"))

	fun decrypt(encString: String, key: SymmetricKey): ByteArray {
		require(encString.startsWith("2.")) { "expected an AES-CBC-256 + HMAC EncString (type 2)" }
		val (iv, data, mac) = encString.removePrefix("2.").split('|').also { require(it.size == 3) { "malformed EncString" } }.map(b64::decode)
		check(MessageDigest.isEqual(hmac(key.mac, iv + data), mac)) { "wrong key or password: the MAC doesn't match" }
		return aes(Cipher.DECRYPT_MODE, key.enc, iv, data)
	}

	fun encrypt(plain: ByteArray, key: SymmetricKey): String {
		val iv = ByteArray(16).also(random::nextBytes)
		val data = aes(Cipher.ENCRYPT_MODE, key.enc, iv, plain)
		return "2.${b64e.encodeToString(iv)}|${b64e.encodeToString(data)}|${b64e.encodeToString(hmac(key.mac, iv + data))}"
	}

	fun encryptString(text: String, key: SymmetricKey) = encrypt(text.toByteArray(Charsets.UTF_8), key)

	fun decryptString(encString: String, key: SymmetricKey) = String(decrypt(encString, key), Charsets.UTF_8)

	fun rsaDecrypt(encString: String, privateKey: PrivateKey): ByteArray {
		require(encString.startsWith("4.")) { "expected an RSA-OAEP EncString (type 4)" }
		return oaep(Cipher.DECRYPT_MODE, privateKey).doFinal(b64.decode(encString.removePrefix("4.")))
	}

	fun rsaEncrypt(plain: ByteArray, publicKey: PublicKey): String =
		"4." + b64e.encodeToString(oaep(Cipher.ENCRYPT_MODE, publicKey).doFinal(plain))

	fun privateKey(pkcs8: ByteArray): PrivateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))

	fun publicKey(base64: String): PublicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(b64.decode(base64)))

	fun organizationKey(password: String, email: String, iterations: Int, protectedUserKey: String, protectedPrivateKey: String, protectedOrgKey: String): SymmetricKey {
		val userKey = SymmetricKey(decrypt(protectedUserKey, stretch(masterKey(password, email, iterations))))
		val privateKey = privateKey(decrypt(protectedPrivateKey, userKey))
		return SymmetricKey(rsaDecrypt(protectedOrgKey, privateKey))
	}

	private fun hkdfExpand(prk: ByteArray, info: String): ByteArray = hmac(prk, info.toByteArray() + byteArrayOf(1))

	private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
		Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

	private fun aes(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
		Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(data)

	private fun oaep(mode: Int, key: java.security.Key): Cipher =
		Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
			init(mode, key, OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
		}
}
