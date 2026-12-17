package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppPreferences
import com.example.data.local.TomoBirdDatabase
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.sources.SourceRegistry
import com.example.data.update.AppUpdateManager
import com.example.data.update.DonationConfig
import com.example.data.update.UpdateDialogState
import com.example.data.update.UpdateManifestParser
import com.example.util.AppConstants
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUpdateSystemTest {

    private lateinit var context: Context
    private lateinit var db: TomoBirdDatabase
    private lateinit var preferences: AppPreferences
    private lateinit var adBlockEngine: AdBlockEngine
    private lateinit var networkClient: NetworkClient
    private lateinit var sourceRegistry: SourceRegistry

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferences = AppPreferences(context)
        adBlockEngine = AdBlockEngine()
        networkClient = NetworkClient(
            adBlockEngine = adBlockEngine,
            initialDnsProvider = DnsProvider.SYSTEM_DNS,
            allowLocalhostForTesting = true
        )
        sourceRegistry = SourceRegistry(
            context = context,
            sourceConfigDao = db.sourceConfigDao(),
            networkClient = networkClient,
            preferredLanguageProvider = { "pt-br" }
        )
    }

    @After
    fun tearDown() {
        db.close()
        File(context.cacheDir, AppUpdateManager.UPDATES_CACHE_SUBDIR).deleteRecursively()
        AdBlockEngine.remoteHostsFile(context).delete()
    }

    @Test
    fun `default update manifest url matches exact repository raw url and applicationId is locked`() {
        assertEquals(
            "https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/update-manifest.json",
            AppConstants.DEFAULT_UPDATE_MANIFEST_URL
        )
        assertEquals("io.github.gabrielzxaabit.zorakhqs", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun `preferences keep updateManifestUrl locked to default official manifest`() = runTest {
        preferences.setUpdateManifestUrl("https://evil.example.com/custom-manifest.json")
        val settings = preferences.settingsFlow.first()
        assertEquals(AppConstants.DEFAULT_UPDATE_MANIFEST_URL, settings.updateManifestUrl)
    }

    @Test
    fun `parse decodes full and partial UpdateManifest json safely`() {
        val raw = """
            {
              "schemaVersion": 1,
              "app": {
                "versionCode": 10200,
                "versionName": "1.2.0",
                "mandatory": true,
                "changelog": "- Novo leitor\n- Correções",
                "apkUrl": "https://github.com/gabrielzxaa-bit/zorak-hqs/releases/download/v1.2.0/zorak-hqs-v1.2.0.apk",
                "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
              },
              "sources": {
                "version": 5,
                "changelog": "Seletores atualizados",
                "url": "https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/sources.json"
              },
              "adblock": {
                "version": 3,
                "url": "https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/adblock-hosts.txt"
              }
            }
        """.trimIndent()

        val manifest = UpdateManifestParser.parse(raw)
        assertNotNull(manifest.app)
        assertEquals(10200, manifest.app?.versionCode)
        assertEquals("1.2.0", manifest.app?.versionName)
        assertEquals(true, manifest.app?.mandatory)
        assertEquals(5, manifest.sources?.version)
        assertEquals("Seletores atualizados", manifest.sources?.changelog)
        assertEquals(3, manifest.adblock?.version)

        val partial = UpdateManifestParser.parse("""{"sources":{"version":2,"url":"https://example.com/sources.json"}}""")
        assertEquals(null, partial.app)
        assertEquals(2, partial.sources?.version)
        assertEquals(null, partial.adblock)
    }

    @Test
    fun `version comparison handles newer, same, ignored, manual and mandatory updates`() {
        val optionalManifest = UpdateManifestParser.parse(
            """
            {
              "app": {
                "versionCode": 200,
                "versionName": "1.1.0",
                "mandatory": false,
                "changelog": "Melhorias",
                "apkUrl": "https://example.com/app.apk",
                "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
              },
              "sources": {
                "version": 4,
                "url": "https://example.com/sources.json"
              },
              "adblock": {
                "version": 2,
                "url": "https://example.com/adblock-hosts.txt"
              }
            }
            """.trimIndent()
        )

        // Newer app + newer sources + newer adblock
        val fresh = UpdateManifestParser.evaluate(
            manifest = optionalManifest,
            currentAppVersionCode = 100,
            currentAppVersionName = "1.0.0",
            installedSourcesVersion = 3,
            installedAdblockVersion = 1,
            ignoredAppVersionCode = 0,
            manual = false
        )
        assertTrue(fresh.hasAppUpdate)
        assertTrue(fresh.hasSourcesUpdate)
        assertTrue(fresh.hasAdblockUpdate)
        assertTrue(fresh.hasAnyUpdate)
        assertFalse(fresh.appUpdateIgnored)

        // Ignored app version is suppressed on auto check, but still shown on manual check
        val autoIgnored = UpdateManifestParser.evaluate(
            manifest = optionalManifest,
            currentAppVersionCode = 100,
            currentAppVersionName = "1.0.0",
            installedSourcesVersion = 4,
            installedAdblockVersion = 2,
            ignoredAppVersionCode = 200,
            manual = false
        )
        assertFalse(autoIgnored.hasAppUpdate)
        assertTrue(autoIgnored.appUpdateIgnored)
        assertFalse(autoIgnored.hasAnyUpdate)

        val manualOverride = UpdateManifestParser.evaluate(
            manifest = optionalManifest,
            currentAppVersionCode = 100,
            currentAppVersionName = "1.0.0",
            installedSourcesVersion = 4,
            installedAdblockVersion = 2,
            ignoredAppVersionCode = 200,
            manual = true
        )
        assertTrue(manualOverride.hasAppUpdate)
        assertFalse(manualOverride.appUpdateIgnored)

        // Already up to date
        val upToDate = UpdateManifestParser.evaluate(
            manifest = optionalManifest,
            currentAppVersionCode = 200,
            currentAppVersionName = "1.1.0",
            installedSourcesVersion = 4,
            installedAdblockVersion = 2,
            ignoredAppVersionCode = 0,
            manual = true
        )
        assertFalse(upToDate.hasAnyUpdate)

        // Mandatory update cannot be ignored even on auto check
        val mandatoryManifest = optionalManifest.copy(
            app = optionalManifest.app?.copy(mandatory = true)
        )
        val mandatoryEval = UpdateManifestParser.evaluate(
            manifest = mandatoryManifest,
            currentAppVersionCode = 100,
            currentAppVersionName = "1.0.0",
            installedSourcesVersion = 4,
            installedAdblockVersion = 2,
            ignoredAppVersionCode = 200,
            manual = false
        )
        assertTrue(mandatoryEval.hasAppUpdate)
        assertTrue(mandatoryEval.isMandatory)
        assertFalse(mandatoryEval.appUpdateIgnored)
    }

    @Test
    fun `sha256 computation and verification validates files accurately`() {
        val tempFile = File(context.cacheDir, "sha_test_payload.bin")
        val payload = "Zorak HQs APK payload verification".toByteArray(Charsets.UTF_8)
        tempFile.writeBytes(payload)
        try {
            val expected = AppUpdateManager.computeSha256(payload)
            assertEquals(64, expected.length)
            assertEquals(expected, AppUpdateManager.computeSha256(tempFile))
            assertTrue(AppUpdateManager.verifySha256(tempFile, expected))
            assertTrue(AppUpdateManager.verifySha256(tempFile, "SHA256:${expected.uppercase()}"))
            assertFalse(AppUpdateManager.verifySha256(tempFile, "0".repeat(64)))
            assertFalse(AppUpdateManager.verifySha256(tempFile, "not-a-valid-sha"))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `downloadApk emits progress and keeps file when sha256 matches, deletes file when corrupted`() = runTest {
        val apkBytes = ByteArray(128 * 1024) { idx -> (idx % 251).toByte() }
        val validSha = AppUpdateManager.computeSha256(apkBytes)
        val wrongSha = "f".repeat(64)

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", AppUpdateManager.APK_MIME_TYPE)
                    .setBody(Buffer().write(apkBytes))
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", AppUpdateManager.APK_MIME_TYPE)
                    .setBody(Buffer().write(apkBytes))
            )

            val manager = AppUpdateManager(
                context = context,
                preferences = preferences,
                networkClient = networkClient,
                sourceRegistry = sourceRegistry,
                adBlockEngine = adBlockEngine
            )

            val progressEvents = mutableListOf<Float>()
            val successResult = manager.downloadApk(
                apkUrl = server.url("/zorak-hqs-v1.1.0.apk").toString(),
                expectedSha256 = validSha,
                onProgress = { progressEvents.add(it) }
            )
            assertTrue("Expected APK download success: ${successResult.exceptionOrNull()}", successResult.isSuccess)
            val downloadedFile = successResult.getOrThrow()
            assertTrue(downloadedFile.exists())
            assertEquals(AppUpdateManager.APK_UPDATE_FILENAME, downloadedFile.name)
            assertEquals(apkBytes.size.toLong(), downloadedFile.length())
            assertTrue(progressEvents.first() == 0f)
            assertTrue(progressEvents.last() == 1f)

            // Corrupted SHA-256 must fail and remove the corrupted APK
            val failResult = manager.downloadApk(
                apkUrl = server.url("/zorak-hqs-corrupted.apk").toString(),
                expectedSha256 = wrongSha
            )
            assertTrue(failResult.isFailure)
            assertFalse("Corrupted APK must be deleted", manager.targetApkFile().exists())
            assertFalse(
                "Partial APK must be deleted",
                File(manager.updatesCacheDir(), "${AppUpdateManager.APK_UPDATE_FILENAME}.part").exists()
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `checkForUpdates and applyHotUpdates update sources preserving user state and reload AdBlockEngine`() = runTest {
        sourceRegistry.initialize()
        // Pre-seed a custom source with user state enabled = false and displayOrder = 7
        val initialSourceJson = """
            {
              "id": "ota_test_site",
              "name": "OTA Site Old",
              "baseUrl": "https://old.example.com",
              "language": "pt-br",
              "preset": "MADARA_WP",
              "enabled": false,
              "displayOrder": 7
            }
        """.trimIndent()
        assertTrue(sourceRegistry.saveJsonSource(initialSourceJson).isSuccess)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/update-manifest.json" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "app": {
                            "versionCode": 1,
                            "versionName": "1.0.0",
                            "mandatory": false,
                            "changelog": "Atual",
                            "apkUrl": "${server.url("/zorak.apk")}",
                            "sha256": "${"a".repeat(64)}"
                          },
                          "sources": {
                            "version": 2,
                            "changelog": "Novo domínio para ota_test_site",
                            "url": "${server.url("/sources.json")}"
                          },
                          "adblock": {
                            "version": 3,
                            "url": "${server.url("/adblock-hosts.txt")}"
                          }
                        }
                        """.trimIndent()
                    )

                    "/sources.json" -> MockResponse().setResponseCode(200).setBody(
                        """
                        [
                          {
                            "id": "ota_test_site",
                            "name": "OTA Site Updated",
                            "baseUrl": "https://new.example.com",
                            "language": "pt-br",
                            "preset": "MADARA_WP",
                            "enabled": true,
                            "displayOrder": 1
                          }
                        ]
                        """.trimIndent()
                    )

                    "/adblock-hosts.txt" -> MockResponse().setResponseCode(200).setBody(
                        """
                        # OTA AdBlock list
                        0.0.0.0 new-ota-tracker.example
                        popunder.ota-ads.example
                        """.trimIndent()
                    )

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            preferences.setInstalledSourcesVersion(1)
            preferences.setInstalledAdblockVersion(1)

            val manager = AppUpdateManager(
                context = context,
                preferences = preferences,
                networkClient = networkClient,
                sourceRegistry = sourceRegistry,
                adBlockEngine = adBlockEngine,
                currentVersionCodeProvider = { 1 },
                currentVersionNameProvider = { "1.0.0" },
                manifestUrlProvider = { server.url("/update-manifest.json").toString() }
            )

            val check = manager.checkForUpdates(manual = true)
            assertTrue("checkForUpdates failed: ${check.exceptionOrNull()}", check.isSuccess)
            val availability = check.getOrThrow()
            assertFalse(availability.hasAppUpdate)
            assertTrue(availability.hasSourcesUpdate)
            assertTrue(availability.hasAdblockUpdate)
            assertTrue(manager.dialogState.value is UpdateDialogState.Available)

            val hotResult = manager.applyHotUpdates(availability.manifest)
            assertTrue("applyHotUpdates failed: ${hotResult.exceptionOrNull()}", hotResult.isSuccess)
            val applied = hotResult.getOrThrow()
            assertEquals(1, applied.sourcesUpdatedCount)
            assertEquals(2, applied.newSourcesVersion)
            assertEquals(2, applied.adblockDomainsCount)
            assertEquals(3, applied.newAdblockVersion)

            // Verify source URL/name updated while preserving user's enabled=false and displayOrder=7
            val updatedEntity = db.sourceConfigDao().getSource("ota_test_site")
            assertNotNull(updatedEntity)
            assertEquals("OTA Site Updated", updatedEntity?.name)
            assertEquals("https://new.example.com", updatedEntity?.baseUrl)
            assertEquals(false, updatedEntity?.enabled)
            assertEquals(7, updatedEntity?.displayOrder)

            // Verify AdBlockEngine reloaded immediately
            assertTrue(adBlockEngine.shouldBlockHost("cdn.new-ota-tracker.example"))
            assertTrue(adBlockEngine.shouldBlockHost("popunder.ota-ads.example"))

            // Verify versions persisted in DataStore
            val savedSettings = preferences.settingsFlow.first()
            assertEquals(2, savedSettings.installedSourcesVersion)
            assertEquals(3, savedSettings.installedAdblockVersion)

            // Re-checking now must report everything up to date
            val recheck = manager.checkForUpdates(manual = true).getOrThrow()
            assertFalse(recheck.hasAnyUpdate)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `donation config validation enforces Pix key, name 25 chars, city 15 chars and EMV limits`() {
        val valid = DonationConfig(
            pixKey = "02364a25-ffac-492b-b03a-bfc9159e4559",
            pixKeyType = "Chave Aleatória",
            recipientName = "Gabriel",
            city = "SAO PAULO"
        )
        assertNotNull(valid.validatedOrNull())

        // Boundary lengths accepted
        assertNotNull(
            DonationConfig(
                pixKey = "a".repeat(77),
                pixKeyType = "Email",
                recipientName = "A".repeat(25),
                city = "B".repeat(15)
            ).validatedOrNull()
        )

        // Invalid cases rejected
        assertNull(valid.copy(pixKey = "   ").validatedOrNull())
        assertNull(valid.copy(pixKey = "a".repeat(78)).validatedOrNull()) // Exceeds EMV field 26 limit (99 bytes)
        assertNull(valid.copy(pixKeyType = "").validatedOrNull())
        assertNull(valid.copy(recipientName = "").validatedOrNull())
        assertNull(valid.copy(recipientName = "N".repeat(26)).validatedOrNull())
        assertNull(valid.copy(recipientName = "!!!").validatedOrNull())
        assertNull(valid.copy(city = "").validatedOrNull())
        assertNull(valid.copy(city = "C".repeat(16)).validatedOrNull())
        assertNull(valid.copy(city = "@@@").validatedOrNull())
    }

    @Test
    fun `remote donation sync falls back to AppConstants, persists valid updates, and preserves valid data when invalid or absent`() = runTest {
        // 1. Default fallback to AppConstants before any remote sync
        val initialPix = preferences.settingsFlow.first().donationPix
        assertEquals(AppConstants.PIX_KEY, initialPix.pixKey)
        assertEquals(AppConstants.PIX_KEY_TYPE, initialPix.pixKeyType)
        assertEquals(AppConstants.PIX_RECIPIENT_NAME, initialPix.recipientName)
        assertEquals(AppConstants.PIX_CITY, initialPix.city)

        val server = MockWebServer()
        // Response 1: valid remote donation update (no app/sources/adblock bump required)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "schemaVersion": 1,
                  "app": { "versionCode": 10000, "versionName": "1.0.0", "apkUrl": "", "sha256": "" },
                  "donation": {
                    "pixKey": "apoio@zorakhqs.example",
                    "pixKeyType": "E-mail",
                    "recipientName": "Zorak Dev Team",
                    "city": "CURITIBA"
                  }
                }
                """.trimIndent()
            )
        )
        // Response 2: invalid donation (recipientName > 25 chars and city > 15 chars)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "schemaVersion": 1,
                  "app": { "versionCode": 10000, "versionName": "1.0.0", "apkUrl": "", "sha256": "" },
                  "donation": {
                    "pixKey": "invalido@example.com",
                    "pixKeyType": "E-mail",
                    "recipientName": "Nome Muito Longo Com Mais De Vinte E Cinco Caracteres",
                    "city": "CIDADE MUITO LONGA DEMAIS"
                  }
                }
                """.trimIndent()
            )
        )
        // Response 3: donation block completely absent
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "schemaVersion": 1,
                  "app": { "versionCode": 10000, "versionName": "1.0.0", "apkUrl": "", "sha256": "" }
                }
                """.trimIndent()
            )
        )
        server.start()
        try {
            val manager = AppUpdateManager(
                context = context,
                preferences = preferences,
                networkClient = networkClient,
                sourceRegistry = sourceRegistry,
                adBlockEngine = adBlockEngine,
                currentVersionCodeProvider = { 10000 },
                currentVersionNameProvider = { "1.0.0" },
                manifestUrlProvider = { server.url("/update-manifest.json").toString() }
            )

            // Sync 1: valid remote donation persisted
            assertTrue(manager.checkForUpdates(manual = false).isSuccess)
            val updatedPix = preferences.settingsFlow.first().donationPix
            assertEquals("apoio@zorakhqs.example", updatedPix.pixKey)
            assertEquals("E-mail", updatedPix.pixKeyType)
            assertEquals("Zorak Dev Team", updatedPix.recipientName)
            assertEquals("CURITIBA", updatedPix.city)

            // Sync 2: invalid donation must be ignored without overwriting valid persisted data
            assertTrue(manager.checkForUpdates(manual = false).isSuccess)
            val afterInvalid = preferences.settingsFlow.first().donationPix
            assertEquals("apoio@zorakhqs.example", afterInvalid.pixKey)
            assertEquals("Zorak Dev Team", afterInvalid.recipientName)
            assertEquals("CURITIBA", afterInvalid.city)

            // Sync 3: absent donation must be ignored without overwriting valid persisted data
            assertTrue(manager.checkForUpdates(manual = false).isSuccess)
            val afterAbsent = preferences.settingsFlow.first().donationPix
            assertEquals("apoio@zorakhqs.example", afterAbsent.pixKey)
            assertEquals("E-mail", afterAbsent.pixKeyType)
            assertEquals("Zorak Dev Team", afterAbsent.recipientName)
            assertEquals("CURITIBA", afterAbsent.city)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `root OTA files exist, parse cleanly and match repository URLs and AppConstants donation`() {
        val repoRoot = File("..").canonicalFile
        val manifestFile = File(repoRoot, "update-manifest.json")
        val sourcesFile = File(repoRoot, "sources.json")
        val adblockFile = File(repoRoot, "adblock-hosts.txt")

        assertTrue("Root update-manifest.json must exist", manifestFile.exists())
        assertTrue("Root sources.json must exist", sourcesFile.exists())
        assertTrue("Root adblock-hosts.txt must exist", adblockFile.exists())

        val manifest = UpdateManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
        assertTrue("Manifest versionCode must be >= 10000", (manifest.app?.versionCode ?: 0) >= 10000)
        assertTrue("Manifest versionName must not be blank", !manifest.app?.versionName.isNullOrBlank())
        assertEquals(
            "https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/sources.json",
            manifest.sources?.url
        )
        assertEquals(
            "https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/adblock-hosts.txt",
            manifest.adblock?.url
        )

        val donation = manifest.donation?.validatedOrNull()
        assertNotNull("Root manifest donation block must be present and valid", donation)
        assertEquals(AppConstants.PIX_KEY, donation?.pixKey)
        assertEquals(AppConstants.PIX_KEY_TYPE, donation?.pixKeyType)
        assertEquals(AppConstants.PIX_RECIPIENT_NAME, donation?.recipientName)
        assertEquals(AppConstants.PIX_CITY, donation?.city)

        val adblockDomains = AdBlockEngine.parseHostsText(adblockFile.readText(Charsets.UTF_8))
        assertTrue("Root adblock-hosts.txt must contain domains", adblockDomains.size >= 50)
    }
}
