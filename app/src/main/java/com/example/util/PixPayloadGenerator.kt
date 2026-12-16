package com.example.util

import java.text.Normalizer
import java.util.Locale

/**
 * Pure-Kotlin EMV BR Code (Pix Copia e Cola) generator compliant with BACEN specification,
 * including real CRC16-CCITT (polynomial 0x1021, initial value 0xFFFF).
 */
object PixPayloadGenerator {

    const val MAX_PIX_KEY_BYTES = 77
    const val MAX_PIX_KEY_TYPE_LENGTH = 40
    const val MAX_RECIPIENT_NAME_LENGTH = 25
    const val MAX_CITY_LENGTH = 15
    const val MAX_MERCHANT_ACCOUNT_BYTES = 99

    /**
     * Validates remote or local Pix donation metadata strictly against BACEN EMV BR Code limits:
     * non-blank key fitting field 26 (<= 99 bytes total, <= 77 key bytes), non-blank key type,
     * recipient name up to 25 chars and city up to 15 chars with valid sanitized EMV representation.
     */
    fun isValidDonationFields(
        pixKey: String,
        pixKeyType: String,
        recipientName: String,
        city: String
    ): Boolean {
        val cleanKey = pixKey.trim()
        val cleanType = pixKeyType.trim()
        val cleanName = recipientName.trim()
        val cleanCity = city.trim()

        if (cleanKey.isEmpty() || cleanKey.any { it.isISOControl() }) return false
        if (cleanType.isEmpty() || cleanType.length > MAX_PIX_KEY_TYPE_LENGTH || cleanType.any { it.isISOControl() }) return false
        if (cleanName.isEmpty() || cleanName.length > MAX_RECIPIENT_NAME_LENGTH || cleanName.any { it.isISOControl() }) return false
        if (cleanCity.isEmpty() || cleanCity.length > MAX_CITY_LENGTH || cleanCity.any { it.isISOControl() }) return false

        val keyBytes = cleanKey.toByteArray(Charsets.UTF_8).size
        if (keyBytes <= 0 || keyBytes > MAX_PIX_KEY_BYTES) return false

        val sanitizedName = sanitizeEmvText(cleanName, MAX_RECIPIENT_NAME_LENGTH)
        val sanitizedCity = sanitizeEmvText(cleanCity, MAX_CITY_LENGTH)
        if (sanitizedName.isBlank() || sanitizedName.toByteArray(Charsets.UTF_8).size > MAX_RECIPIENT_NAME_LENGTH) return false
        if (sanitizedCity.isBlank() || sanitizedCity.toByteArray(Charsets.UTF_8).size > MAX_CITY_LENGTH) return false

        val baseMerchantAccountBytes =
            (tlv("00", "br.gov.bcb.pix") + tlv("01", cleanKey)).toByteArray(Charsets.UTF_8).size
        if (baseMerchantAccountBytes > MAX_MERCHANT_ACCOUNT_BYTES) return false

        val payload = generatePixCopiaECola(
            pixKey = cleanKey,
            recipientName = cleanName,
            city = cleanCity
        )
        if (payload.length < 16) return false
        val bodyWithoutCrc = payload.dropLast(4)
        val embeddedCrc = payload.takeLast(4)
        return computeCrc16Ccitt(bodyWithoutCrc) == embeddedCrc
    }

    fun generatePixCopiaECola(
        pixKey: String = AppConstants.PIX_KEY,
        recipientName: String = AppConstants.PIX_RECIPIENT_NAME,
        city: String = AppConstants.PIX_CITY,
        txId: String = "ZORAKHQSAPOIO",
        description: String = "Apoio voluntario Zorak HQs",
        amount: Double? = null
    ): String {
        val cleanKey = pixKey.trim().take(77)
        val cleanName = sanitizeEmvText(recipientName, maxLen = 25).ifBlank { "ZORAK HQS" }
        val cleanCity = sanitizeEmvText(city, maxLen = 15).ifBlank { "SAO PAULO" }
        val cleanTxId = sanitizeAlphaNum(txId, maxLen = 25).ifBlank { "***" }
        val baseMerchantAccount = tlv("00", "br.gov.bcb.pix") + tlv("01", cleanKey)
        // EMV TLV length field is strictly 2 digits (max 99 bytes total for field 26)
        val maxDescBytes = (99 - baseMerchantAccount.toByteArray(Charsets.UTF_8).size - 4).coerceAtLeast(0)
        val cleanDesc = sanitizeEmvText(description, maxLen = minOf(40, maxDescBytes))

        val merchantAccountContent = buildString {
            append(baseMerchantAccount)
            if (cleanDesc.isNotBlank()) {
                append(tlv("02", cleanDesc))
            }
        }

        val additionalDataContent = tlv("05", cleanTxId)

        val payloadWithoutCrc = buildString {
            append(tlv("00", "01"))                        // Payload Format Indicator
            append(tlv("26", merchantAccountContent))      // Merchant Account Information (Pix)
            append(tlv("52", "0000"))                      // Merchant Category Code
            append(tlv("53", "986"))                       // Transaction Currency (BRL = 986)
            if (amount != null && amount > 0.0) {
                append(tlv("54", String.format(Locale.US, "%.2f", amount)))
            }
            append(tlv("58", "BR"))                        // Country Code
            append(tlv("59", cleanName))                   // Merchant Name
            append(tlv("60", cleanCity))                   // Merchant City
            append(tlv("62", additionalDataContent))       // Additional Data Field Template
            append("6304")                                 // CRC16 ID + Length (4 hex chars)
        }

        val crcHex = computeCrc16Ccitt(payloadWithoutCrc)
        return payloadWithoutCrc + crcHex
    }

    /**
     * Computes CRC16-CCITT (False) using polynomial 0x1021 and initial register 0xFFFF.
     */
    fun computeCrc16Ccitt(input: String): String {
        var crc = 0xFFFF
        val bytes = input.toByteArray(Charsets.UTF_8)
        for (byte in bytes) {
            crc = crc xor ((byte.toInt() and 0xFF) shl 8)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return String.format(Locale.US, "%04X", crc and 0xFFFF)
    }

    private fun tlv(id: String, value: String): String {
        val len = String.format(Locale.US, "%02d", value.toByteArray(Charsets.UTF_8).size)
        return "$id$len$value"
    }

    private fun sanitizeEmvText(raw: String, maxLen: Int): String {
        val normalized = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^A-Za-z0-9 .\\-]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .uppercase(Locale.US)
        return normalized.take(maxLen)
    }

    private fun sanitizeAlphaNum(raw: String, maxLen: Int): String {
        return raw.replace(Regex("[^A-Za-z0-9]"), "").uppercase(Locale.US).take(maxLen)
    }
}
