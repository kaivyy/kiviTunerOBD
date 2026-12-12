package com.kaivylabs.kivitunerobd.design.i18n

import com.kaivylabs.kivitunerobd.core.model.AccentPreset
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.core.model.PollingRatePreset
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.data.storage.AdapterHistoryRecord
import com.kaivylabs.kivitunerobd.data.storage.DataRetentionPolicy
import com.kaivylabs.kivitunerobd.data.storage.DiagnosticSessionSummary
import com.kaivylabs.kivitunerobd.data.storage.KiviStorageRepository
import com.kaivylabs.kivitunerobd.data.storage.LiveDataSampleRow
import com.kaivylabs.kivitunerobd.data.storage.RecordedDtcEntry
import com.kaivylabs.kivitunerobd.data.storage.StorageStats
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.pid.PidCategory
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.features.settings.howToUseDtcPrefixes
import com.kaivylabs.kivitunerobd.features.settings.howToUseFeatures
import com.kaivylabs.kivitunerobd.features.settings.howToUseGlossary
import com.kaivylabs.kivitunerobd.features.settings.howToUseNormalRanges
import com.kaivylabs.kivitunerobd.features.settings.howToUseSteps
import com.kaivylabs.kivitunerobd.features.settings.howToUseTroubleshooting
import com.kaivylabs.kivitunerobd.features.settings.howToUseVehicleGuides
import com.kaivylabs.kivitunerobd.navigation.AppDestination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KiviI18nAndGuideTest {

    private class InMemorySettingsRepo : KiviStorageRepository {
        private val settings = mutableMapOf<String, String>()

        override fun loadAppSettingSync(key: String): String? = settings[key]
        override suspend fun loadAppSetting(key: String): String? = settings[key]
        override suspend fun saveAppSetting(key: String, value: String) {
            settings[key] = value
        }

        override suspend fun loadVehicles(): List<VehicleProfile> = emptyList()
        override suspend fun loadActiveVehicleId(): String? = null
        override suspend fun upsertVehicle(profile: VehicleProfile) = Unit
        override suspend fun setActiveVehicle(vehicleId: String?) = Unit
        override suspend fun deleteVehicle(vehicleId: String) = Unit
        override suspend fun recordAdapterConnection(record: AdapterHistoryRecord) = Unit
        override suspend fun listRecentAdapters(limit: Int): List<AdapterHistoryRecord> = emptyList()
        override suspend fun createSession(session: DiagnosticSessionSummary) = Unit
        override suspend fun updateSessionDiagnosticSummary(
            sessionId: String,
            vehicleId: String?,
            milOn: Boolean?,
            dtcSummary: String?,
            readinessSummary: String?,
            reportText: String?
        ) = Unit
        override suspend fun finishSession(sessionId: String, endedAtMs: Long) = Unit
        override suspend fun listSessions(limit: Int): List<DiagnosticSessionSummary> = emptyList()
        override suspend fun getSession(sessionId: String): DiagnosticSessionSummary? = null
        override suspend fun deleteSession(sessionId: String) = Unit
        override suspend fun pruneByPolicy(policy: DataRetentionPolicy, nowMs: Long): Int = 0
        override suspend fun clearAllHistory() = Unit
        override suspend fun replaceSessionDtcs(sessionId: String, dtcs: List<DtcRecord>) = Unit
        override suspend fun loadSessionDtcs(sessionId: String): List<RecordedDtcEntry> = emptyList()
        override suspend fun insertLiveSamplesBatch(sessionId: String, samples: List<LiveDataSampleRow>) = Unit
        override suspend fun listSessionSignals(sessionId: String): List<com.kaivylabs.kivitunerobd.data.storage.LiveDataSignal> = emptyList()
        override suspend fun streamSessionSamples(
            sessionId: String,
            chunkSize: Int,
            onChunk: suspend (List<LiveDataSampleRow>) -> Unit
        ) = Unit
        override suspend fun loadSessionSamples(sessionId: String, limit: Int): List<LiveDataSampleRow> = emptyList()
        override suspend fun storageStats(): StorageStats = StorageStats()
    }

    @Test
    fun `language code parser resolves english and indonesian deterministically`() {
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode(null))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode("unknown"))
        assertEquals(AppLanguage.INDONESIAN, AppLanguage.fromCode("id"))
        assertEquals(AppLanguage.INDONESIAN, AppLanguage.fromCode("in"))
        assertEquals(AppLanguage.INDONESIAN, AppLanguage.fromCode("INDONESIAN"))
    }

    @Test
    fun `all domain labels translate cleanly for english and indonesian without em dashes`() {
        val sampleStates = listOf(
            ConnectionState.Disconnected,
            ConnectionState.Connecting("BLE"),
            ConnectionState.AdapterConnected("ELM327"),
            ConnectionState.AdapterInitialized("ELM327", "v1.5"),
            ConnectionState.VehicleBusDetected("CAN 11-bit"),
            ConnectionState.SessionReady("ISO 15765-4", 1),
            ConnectionState.Error("Timeout")
        )
        for (lang in AppLanguage.entries) {
            assertTrue(localizedText(lang, "Save", "Simpan").isNotBlank())
            AppDestination.entries.forEach { dest ->
                val text = dest.localizedLabel(lang)
                assertTrue(text.isNotBlank())
                assertFalse(text.contains('\u2014'))
            }
            sampleStates.forEach { st ->
                val text = st.localizedBadgeLabel(lang)
                assertTrue(text.isNotBlank())
                assertFalse(text.contains('\u2014'))
            }
            PollingRatePreset.entries.forEach { preset ->
                val text = preset.localizedName(lang)
                assertTrue(text.isNotBlank())
                assertFalse(text.contains('\u2014'))
            }
            DataRetentionPolicy.entries.forEach { policy ->
                val text = policy.localizedName(lang)
                assertTrue(text.isNotBlank())
                assertFalse(text.contains('\u2014'))
            }
            AccentPreset.entries.forEach { accent ->
                val text = accent.localizedName(lang)
                assertTrue(text.isNotBlank())
                assertFalse(text.contains('\u2014'))
            }
            PidCategory.entries.forEach { cat ->
                val text = cat.localizedName(lang)
                assertTrue(text.isNotBlank())
                assertFalse(text.contains('\u2014'))
            }
        }
        assertNotEquals(
            AppDestination.SETTINGS.localizedLabel(AppLanguage.ENGLISH),
            AppDestination.SETTINGS.localizedLabel(AppLanguage.INDONESIAN)
        )
    }

    @Test
    fun `how to use steps and troubleshooting are complete in both languages without em dashes`() {
        val stepsEn = howToUseSteps(AppLanguage.ENGLISH)
        val stepsId = howToUseSteps(AppLanguage.INDONESIAN)
        assertEquals(6, stepsEn.size)
        assertEquals(6, stepsId.size)

        stepsEn.zip(stepsId).forEach { (en, id) ->
            assertEquals(en.number, id.number)
            assertEquals(en.illustration, id.illustration)
            assertTrue(en.title.isNotBlank() && id.title.isNotBlank())
            assertTrue(en.summary.isNotBlank() && id.summary.isNotBlank())
            assertTrue(en.bullets.isNotEmpty() && id.bullets.isNotEmpty())
            assertTrue(en.bullets.all { it.isNotBlank() && !it.contains('\u2014') })
            assertTrue(id.bullets.all { it.isNotBlank() && !it.contains('\u2014') })
            assertTrue(en.tip.isNotBlank() && id.tip.isNotBlank())
            assertNotEquals(en.title, id.title)
            assertFalse(en.summary.contains('\u2014') || id.summary.contains('\u2014'))
            assertFalse(en.tip.contains('\u2014') || id.tip.contains('\u2014'))
        }

        val faqEn = howToUseTroubleshooting(AppLanguage.ENGLISH)
        val faqId = howToUseTroubleshooting(AppLanguage.INDONESIAN)
        assertEquals(8, faqEn.size)
        assertEquals(8, faqId.size)
        assertTrue("raw_ftdi_kline" in faqEn.map { it.id })
        faqEn.zip(faqId).forEach { (en, id) ->
            assertEquals(en.id, id.id)
            assertNotEquals(en.title, id.title)
            assertTrue(en.solution.isNotBlank() && id.solution.isNotBlank())
            assertFalse(en.solution.contains('\u2014') || id.solution.contains('\u2014'))
        }

        val dtcEn = howToUseDtcPrefixes(AppLanguage.ENGLISH)
        val dtcId = howToUseDtcPrefixes(AppLanguage.INDONESIAN)
        assertEquals(4, dtcEn.size)
        assertEquals(4, dtcId.size)
        assertEquals(listOf("P", "C", "B", "U"), dtcEn.map { it.prefix })
        dtcEn.zip(dtcId).forEach { (en, id) ->
            assertEquals(en.prefix, id.prefix)
            assertTrue(en.name.isNotBlank() && id.name.isNotBlank())
            assertTrue(en.plainMeaning.isNotBlank() && id.plainMeaning.isNotBlank())
            assertNotEquals(en.name, id.name)
            assertFalse(en.plainMeaning.contains('\u2014') || id.plainMeaning.contains('\u2014'))
        }

        val rangesEn = howToUseNormalRanges(AppLanguage.ENGLISH)
        val rangesId = howToUseNormalRanges(AppLanguage.INDONESIAN)
        assertEquals(7, rangesEn.size)
        assertEquals(7, rangesId.size)
        assertTrue("afr_lambda" in rangesEn.map { it.id })
        rangesEn.zip(rangesId).forEach { (en, id) ->
            assertEquals(en.id, id.id)
            assertTrue(en.label.isNotBlank() && id.label.isNotBlank())
            assertTrue(en.normalRange.isNotBlank() && id.normalRange.isNotBlank())
            assertTrue(en.watchOut.isNotBlank() && id.watchOut.isNotBlank())
            assertNotEquals(en.label, id.label)
            assertFalse(en.watchOut.contains('\u2014') || id.watchOut.contains('\u2014'))
        }

        val glossaryEn = howToUseGlossary(AppLanguage.ENGLISH)
        val glossaryId = howToUseGlossary(AppLanguage.INDONESIAN)
        assertEquals(7, glossaryEn.size)
        assertEquals(7, glossaryId.size)
        glossaryEn.zip(glossaryId).forEach { (en, id) ->
            assertEquals(en.id, id.id)
            assertTrue(en.term.isNotBlank() && id.term.isNotBlank())
            assertTrue(en.meaning.isNotBlank() && id.meaning.isNotBlank())
            assertNotEquals(en.term, id.term)
            assertFalse(en.meaning.contains('\u2014') || id.meaning.contains('\u2014'))
        }

        val guidesEn = howToUseVehicleGuides(AppLanguage.ENGLISH)
        val guidesId = howToUseVehicleGuides(AppLanguage.INDONESIAN)
        assertEquals(6, guidesEn.size)
        assertEquals(6, guidesId.size)
        guidesEn.zip(guidesId).forEach { (en, id) ->
            assertEquals(en.id, id.id)
            assertTrue(en.title.isNotBlank() && id.title.isNotBlank())
            assertTrue(en.adapterRequired.isNotBlank() && id.adapterRequired.isNotBlank())
            assertFalse(en.summary.contains('\u2014') || id.summary.contains('\u2014'))
        }

        VehicleProtocolProfile.entries.forEach { profile ->
            for (lang in AppLanguage.entries) {
                val title = profile.localizedTitle(lang)
                val summary = profile.localizedSummary(lang)
                assertTrue(title.isNotBlank())
                assertTrue(summary.isNotBlank())
                assertFalse(title.contains('\u2014') || summary.contains('\u2014'))
            }
        }

        val featuresEn = howToUseFeatures(AppLanguage.ENGLISH)
        val featuresId = howToUseFeatures(AppLanguage.INDONESIAN)
        assertEquals(6, featuresEn.size)
        assertEquals(6, featuresId.size)
        featuresEn.zip(featuresId).forEach { (en, id) ->
            assertEquals(en.id, id.id)
            assertTrue(en.title.isNotBlank() && id.title.isNotBlank())
            assertTrue(en.badge.isNotBlank() && id.badge.isNotBlank())
            assertTrue(en.description.isNotBlank() && id.description.isNotBlank())
            assertFalse(en.description.contains('\u2014') || id.description.contains('\u2014'))
        }
    }

    @Test
    fun `app settings storage persists language across synchronous and suspending reads`() = runBlocking {
        val repo: KiviStorageRepository = InMemorySettingsRepo()
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode(repo.loadAppSettingSync("app_language")))

        repo.saveAppSetting("app_language", AppLanguage.INDONESIAN.code)

        assertEquals(AppLanguage.INDONESIAN, AppLanguage.fromCode(repo.loadAppSettingSync("app_language")))
        assertEquals(AppLanguage.INDONESIAN, AppLanguage.fromCode(repo.loadAppSetting("app_language")))

        repo.saveAppSetting("app_language", AppLanguage.ENGLISH.code)
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromCode(repo.loadAppSettingSync("app_language")))
    }
}
