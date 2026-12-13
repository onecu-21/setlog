package com.jimjim.setlog

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * 계정을 대신하는 키. 개인키는 보안 하드웨어(StrongBox 또는 TEE) 밖으로 나오지 않는다.
 * 앱을 지우거나 데이터를 삭제하면 키도 사라진다.
 */
object DeviceKey {
    private const val ALIAS = "setlog-device"
    private const val STORE = "AndroidKeyStore"

    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply { initialize(spec) }.generateKeyPair()
    }

    private fun inHardware(key: PrivateKey): Boolean {
        val info = KeyFactory.getInstance(key.algorithm, STORE).getKeySpec(key, KeyInfo::class.java)
        return if (Build.VERSION.SDK_INT >= 31) {
            info.securityLevel != KeyProperties.SECURITY_LEVEL_SOFTWARE &&
                info.securityLevel != KeyProperties.SECURITY_LEVEL_UNKNOWN
        } else {
            @Suppress("DEPRECATION")
            info.isInsideSecureHardware
        }
    }

    @Synchronized
    private fun privateKey(): PrivateKey {
        if (!store().containsAlias(ALIAS)) {
            try {
                generate(strongBox = true)
            } catch (e: Exception) {
                // StrongBox가 없는 휴대폰은 TEE에 만든다
                generate(strongBox = false)
            }
        }
        val key = store().getKey(ALIAS, null) as PrivateKey
        if (!inHardware(key)) {
            store().deleteEntry(ALIAS)
            throw ApiException("no_secure_hardware", "이 기기는 하드웨어 보안 키를 지원하지 않아요")
        }
        return key
    }

    private fun encode(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** 서버에 보낼 공개키와 서명 */
    fun sign(message: String): Pair<String, String> {
        val key = privateKey()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(message.toByteArray())
            sign()
        }
        return encode(store().getCertificate(ALIAS).publicKey.encoded) to encode(signature)
    }
}
