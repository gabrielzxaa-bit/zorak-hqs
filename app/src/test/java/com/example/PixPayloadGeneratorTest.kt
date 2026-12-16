package com.example

import com.example.data.repository.BackupManga
import com.example.data.repository.ZorakBackupPayload
import com.example.util.AppConstants
import com.example.util.PixPayloadGenerator
import com.example.util.QrCodeGenerator
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixPayloadGeneratorTest {

    @Test
    fun `crc16Ccitt matches standard check vector`() {
        // Standard CRC16/CCITT-FALSE check value for ASCII "123456789" is 0x29B1
        assertEquals("29B1", PixPayloadGenerator.computeCrc16Ccitt("123456789"))
    }

    @Test
    fun `generated pix payload has valid EMV fields and CRC16 checksum`() {
        val payload = PixPayloadGenerator.generatePixCopiaECola(
            pixKey = "123e4567-e89b-12d3-a456-426614174000",
            recipientName = "Equipe Zorak HQs",
            city = "São Paulo",
            txId = "ZORAK01",
            description = "Apoio voluntário",
            amount = 10.50
        )

        assertTrue("Payload must start with EMV version 000201", payload.startsWith("000201"))
        assertTrue("Payload must contain BACEN Pix GUI", payload.contains("0014br.gov.bcb.pix"))
        assertTrue("Payload must contain BRL currency 5303986", payload.contains("5303986"))
        assertTrue("Payload must contain country code 5802BR", payload.contains("5802BR"))
        assertTrue("Payload must contain formatted amount", payload.contains("540510.50"))
        assertTrue("Payload must contain CRC tag 6304", payload.substring(payload.length - 8, payload.length - 4) == "6304")

        val bodyWithoutCrc = payload.dropLast(4)
        val embeddedCrc = payload.takeLast(4)
        assertEquals(PixPayloadGenerator.computeCrc16Ccitt(bodyWithoutCrc), embeddedCrc)
    }

    @Test
    fun `merchant account field respects 99 byte EMV limit even with max length key`() {
        val longKey = "a".repeat(77)
        val payload = PixPayloadGenerator.generatePixCopiaECola(
            pixKey = longKey,
            description = "Descricao muito longa que excederia noventa e nove bytes"
        )
        // Field 26 length must remain 2 digits (<= 99)
        val idx26 = payload.indexOf("26")
        assertTrue(idx26 >= 0)
        val field26Len = payload.substring(idx26 + 2, idx26 + 4).toInt()
        assertTrue("Field 26 length ($field26Len) must be <= 99", field26Len <= 99)

        val bodyWithoutCrc = payload.dropLast(4)
        assertEquals(PixPayloadGenerator.computeCrc16Ccitt(bodyWithoutCrc), payload.takeLast(4))
    }

    @Test
    fun `app constants and backup payload preserve Zorak HQs identity`() {
        assertEquals("Zorak HQs", AppConstants.APP_NAME)
        assertEquals(".zorak.json", AppConstants.BACKUP_FILE_EXTENSION)
        assertTrue(AppConstants.BACKUP_DEFAULT_FILENAME.endsWith(".zorak.json"))

        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val original = ZorakBackupPayload(
            library = listOf(
                BackupManga(
                    id = "mangadex::1",
                    sourceId = "mangadex",
                    url = "https://mangadex.org/title/1",
                    title = "Obra Teste"
                )
            )
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<ZorakBackupPayload>(encoded)
        assertEquals("Zorak HQs", decoded.appName)
        assertEquals(1, decoded.library.size)
        assertEquals("Obra Teste", decoded.library.first().title)
    }

    @Test
    fun `qrCodeGenerator encodes dynamic Pix EMV payload and decodes back accurately`() {
        val defaultPayload = PixPayloadGenerator.generatePixCopiaECola(
            pixKey = AppConstants.PIX_KEY,
            recipientName = AppConstants.PIX_RECIPIENT_NAME,
            city = AppConstants.PIX_CITY
        )
        val remotePayload = PixPayloadGenerator.generatePixCopiaECola(
            pixKey = "nova-chave@zorakhqs.example",
            recipientName = "Equipe Zorak",
            city = "RIO DE JANEIRO"
        )
        assertNotEquals(defaultPayload, remotePayload)

        listOf(defaultPayload, remotePayload).forEach { expectedPayload ->
            val matrix = QrCodeGenerator.encodeMatrix(expectedPayload, size = 256)
            assertNotNull("QR matrix must be generated", matrix)
            val width = matrix!!.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    pixels[y * width + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
                }
            }
            val binaryBitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels)))
            val decoded = QRCodeReader().decode(binaryBitmap)
            assertEquals(expectedPayload, decoded.text)
        }
    }
}
