package com.v2ray.ang.handler

import android.util.Log
import com.tencent.mmkv.MMKV
import com.v2ray.ang.dto.SubscriptionUpdateResult
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionCache
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.MockMakers
import org.mockito.Mockito
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.never
import org.mockito.kotlin.reset
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class SubscriptionIndexTest {
    private val mainValues = mutableMapOf<String, String>()
    private val subValues = mutableMapOf<String, String>()

    private val profiles = mutableMapOf<String, String>()
    private val rawProfiles = mutableMapOf<String, String>()
    private var failedKey: String? = null

    @BeforeEach
    fun prepareStorage() {
        for ((storage, values) in listOf(main to mainValues, subs to subValues, full to profiles, raw to rawProfiles)) {
            reset(storage)
            whenever(storage.decodeString(any())).thenAnswer { values[it.getArgument<String>(0)] }
            whenever(storage.encode(any<String>(), any<String>())).thenAnswer {
                if (it.getArgument<String>(0) == failedKey) return@thenAnswer false
                values[it.getArgument(0)] = it.getArgument(1)
                true
            }
            doAnswer {
                values.remove(it.getArgument<String>(0))
                storage
            }.whenever(storage).remove(any<String>())
            doAnswer {
                it.getArgument<Array<String>>(0).forEach(values::remove)
                null
            }.whenever(storage).removeValuesForKeys(any<Array<String>>())
            whenever(storage.allKeys()).thenAnswer { values.keys.toTypedArray() }
        }
    }

    @Test
    fun duplicateIdsKeepTheirFirstPositionWithoutWritingStorage() {
        val stored = """["second","first","second","third","first"]"""
        mainValues["SUB_IDS"] = stored

        assertEquals(listOf("second", "first", "third"), MmkvManager.decodeSubsList())
        assertEquals(stored, mainValues["SUB_IDS"])
        verify(main, never()).encode(any<String>(), any<String>())
    }

    @Test
    fun duplicateIndexEntriesProduceOnlyOneSubscriptionRow() {
        mainValues["SUB_IDS"] = """["b","a","b","a"]"""
        subValues["a"] = JsonUtil.toJson(SubscriptionItem(remarks = "Alpha"))
        subValues["b"] = JsonUtil.toJson(SubscriptionItem(remarks = "Beta"))

        val rows = MmkvManager.decodeSubscriptions()

        assertEquals(listOf("b", "a"), rows.map { it.guid })
        assertEquals(listOf("Beta", "Alpha"), rows.map { it.subscription.remarks })
    }

    @Test
    fun repeatedAndBlankNamesDoNotMergeDifferentSubscriptions() {
        mainValues["SUB_IDS"] = """["a","b","c","d"]"""
        listOf("a" to "Same", "b" to "Same", "c" to "", "d" to " ").forEach { (id, name) ->
            subValues[id] = JsonUtil.toJson(SubscriptionItem(remarks = name))
        }

        assertEquals(listOf("a", "b", "c", "d"), MmkvManager.decodeSubscriptions().map { it.guid })
    }

    @Test
    fun decodedIndexRemainsMutableAndCanBeSavedInANewOrder() {
        mainValues["SUB_IDS"] = """["a","b","a"]"""
        val ids = MmkvManager.decodeSubsList()
        ids.remove("a")
        ids.add(0, "c")
        MmkvManager.encodeSubsList(ids)

        assertEquals("""["c","b"]""", mainValues["SUB_IDS"])
        assertEquals(listOf("c", "b"), MmkvManager.decodeSubsList())
    }

    @Test
    fun missingBlankAndEmptyIndexesRemainEmpty() {
        assertEquals(emptyList<String>(), MmkvManager.decodeSubsList())
        listOf("", " ", "[]", "null").forEach { stored ->
            mainValues["SUB_IDS"] = stored
            assertEquals(emptyList<String>(), MmkvManager.decodeSubsList())
        }
    }

    @Test
    fun malformedIndexKeepsTheExistingEmptyFallback() {
        mockStatic(Log::class.java).use {
            mainValues["SUB_IDS"] = "{"
            assertEquals(emptyList<String>(), MmkvManager.decodeSubsList())
        }
    }

    @Test
    fun bomberAutoJsonUsesFirstNestedEndpointAndPreservesBalancerAndRouting() {
        val json = """
            [
              {"remarks":"⚡ Авто","inbounds":[],"outbounds":[
                {"tag":"auto-0","protocol":"vless","settings":{"vnext":[{"address":"uk.example.org","port":443}]}},
                {"tag":"auto-1","protocol":"vless","settings":{"vnext":[{"address":"fr.example.org","port":8443}]}}
              ],"routing":{"balancers":[{"tag":"auto","selector":["auto-"],"strategy":{"type":"leastLoad"}}]},
                 "burstObservatory":{"subjectSelector":["auto-"]}},
              {"remarks":"UK","inbounds":[],"outbounds":[
                {"tag":"proxy","protocol":"trojan","settings":{"servers":[{"address":"uk.example.org","port":8443}]}}
              ],"routing":{}}
            ]
        """.trimIndent()
        assertEquals(2 to 0, AngConfigManager.importBatchConfig(json, "a", false))
        val guids = MmkvManager.decodeServerList("a")
        assertEquals(guids.first(), MmkvManager.getSelectServer())
        val auto = MmkvManager.decodeServerConfig(guids.first())
        assertEquals("⚡ Авто", auto?.remarks)
        assertEquals("uk.example.org", auto?.server)
        assertEquals("443", auto?.serverPort)
        assertEquals("8443", MmkvManager.decodeServerConfig(guids.last())?.serverPort)
        val raw = MmkvManager.decodeServerRaw(guids.first()).orEmpty()
        assertTrue(raw.contains("leastLoad"))
        assertTrue(raw.contains("burstObservatory"))
        assertTrue(raw.contains("fr.example.org"))
    }

    @Test
    fun accountNoticeDoesNotReplaceWorkingServers() {
        mainValues["SUB_SERVERS_a"] = """["good"]"""
        val blocked = """{"inbounds":[],"outbounds":[{"protocol":"vless","settings":{"vnext":[{"address":"0.0.0.0","port":1}]}}],"routing":{}}"""
        assertEquals(0 to 0, AngConfigManager.importBatchConfig(blocked, "a", false))
        assertEquals(0 to 0, AngConfigManager.importBatchConfig("vless://test@0.0.0.0:1?type=tcp#Limit", "a", false))
        assertEquals(listOf("good"), MmkvManager.decodeServerList("a"))
    }

    @Test
    fun queuedUpdateRechecksSubscriptionBeforeDispatchWithoutAdvancingTimestamp() {
        val active = SubscriptionItem(url = "https://sub.example.com/a", autoUpdate = true, lastUpdated = 42)
        assertTrue(SubscriptionUpdater.isScheduledUpdateEnabled(active))
        assertEquals(42L, active.lastUpdated)
        assertFalse(SubscriptionUpdater.isScheduledUpdateEnabled(null))
        assertFalse(SubscriptionUpdater.isScheduledUpdateEnabled(active.copy(enabled = false)))
        assertFalse(SubscriptionUpdater.isScheduledUpdateEnabled(active.copy(autoUpdate = false)))
        assertFalse(SubscriptionUpdater.isScheduledUpdateEnabled(active.copy(url = "")))
    }

    @Test
    fun newSubscriptionSelectsTheFirstPublishedServerAndStoresMetadata() {
        val sub = SubscriptionItem(url = "https://sub.example.com/demo")
        val configs = linkedMapOf("auto" to ProfileItem.create(EConfigType.CUSTOM), "second" to ProfileItem.create(EConfigType.VLESS))
        MmkvManager.saveServerProfiles(configs, mapOf("auto" to "raw"), "a", false, sub, isNew = true)
        assertEquals("auto", MmkvManager.getSelectServer())
        assertEquals(listOf("auto", "second"), MmkvManager.decodeServerList("a"))
        assertEquals(listOf(SubscriptionCache("a", sub)), MmkvManager.decodeSubscriptions())
        assertEquals("raw", MmkvManager.decodeServerRaw("auto"))
    }

    @Test
    fun failedPublicationRestoresOldSelectionServersAndRawData() {
        mainValues["SUB_IDS"] = """["a"]"""
        mainValues["SUB_SERVERS_a"] = """["old"]"""
        mainValues["SELECTED_SERVER"] = "old"
        val sub = SubscriptionItem(url = "https://sub.example.com/demo")
        subValues["a"] = JsonUtil.toJson(sub)
        profiles["old"] = JsonUtil.toJson(ProfileItem.create(EConfigType.CUSTOM))
        rawProfiles["old"] = "saved"
        failedKey = "a"
        assertThrows(ProfileStorageException::class.java) {
            MmkvManager.saveServerProfiles(
                mapOf("new" to ProfileItem.create(EConfigType.CUSTOM)), mapOf("new" to "raw"),
                "a", false, sub.copy(lastUpdated = 123),
            )
        }
        assertEquals("old", MmkvManager.getSelectServer())
        assertEquals(listOf("old"), MmkvManager.decodeServerList("a"))
        assertEquals(setOf("old"), profiles.keys)
        assertEquals(mapOf("old" to "saved"), rawProfiles)
        assertEquals(sub, MmkvManager.decodeSubscription("a"))
    }

    @Test
    fun failedFirstImportLeavesNoEmptySubscriptionOrSelection() {
        mainValues["SUB_IDS"] = """["unrelated"]"""
        failedKey = "SUB_IDS"
        assertThrows(ProfileStorageException::class.java) {
            MmkvManager.saveServerProfiles(
                mapOf("new" to ProfileItem.create(EConfigType.VLESS)), emptyMap(),
                "a", false, SubscriptionItem(url = "https://sub.example.com/demo"), isNew = true,
            )
        }
        assertEquals(mapOf("SUB_IDS" to """["unrelated"]"""), mainValues)
        assertTrue(subValues.isEmpty())
        assertTrue(profiles.isEmpty())
    }

    @Test
    fun delayedRefreshCannotResurrectDeletedSubscription() {
        assertThrows(ProfileStorageException::class.java) {
            MmkvManager.saveServerProfiles(
                mapOf("fresh" to ProfileItem.create(EConfigType.VLESS)), emptyMap(),
                "deleted", false, SubscriptionItem(url = "https://sub.example.com/demo"),
            )
        }
        assertTrue(profiles.isEmpty())
        assertTrue(subValues.isEmpty())
        assertTrue(mainValues.isEmpty())
    }

    @Test
    fun refreshKeepsManuallySelectedPolicyGroup() {
        mainValues["SUB_SERVERS_a"] = """["group"]"""
        mainValues["SELECTED_SERVER"] = "group"
        profiles["group"] = JsonUtil.toJson(ProfileItem.create(EConfigType.POLICYGROUP))
        MmkvManager.saveServerProfiles(mapOf("new" to ProfileItem.create(EConfigType.VLESS)), emptyMap(), "a", false)
        assertEquals("group", MmkvManager.getSelectServer())
        assertEquals(listOf("new", "group"), MmkvManager.decodeServerList("a"))
    }

    @Test
    fun reorderRequiresCurrentGenerationAndAnExactPermutation() {
        mainValues["SUB_SERVERS_a"] = """["one","two"]"""
        assertFalse(MmkvManager.reorderServerList(listOf("old", "two"), "a"))
        assertFalse(MmkvManager.reorderServerList(listOf("two", "two"), "a"))
        assertFalse(MmkvManager.reorderServerList(listOf("one"), "a"))
        assertFalse(MmkvManager.reorderServerList(listOf("two", "one"), ""))
        assertEquals(listOf("one", "two"), MmkvManager.decodeServerList("a"))
        assertTrue(MmkvManager.reorderServerList(listOf("two", "one"), "a"))
        assertEquals(listOf("two", "one"), MmkvManager.decodeServerList("a"))
    }

    @Test
    fun reimportRefreshesOnlyRequestedSubscriptionAndCountsOnlySuccessfulDownloads() {
        val original = SubscriptionCache("a", SubscriptionItem(url = "https://sub.example.com/a#Original"))
        val unrelated = SubscriptionCache("b", SubscriptionItem(url = "https://sub.example.com/b"))
        val requested = mutableListOf<SubscriptionCache>()
        val count = AngConfigManager.importSubscriptions(
            listOf("https://sub.example.com/a#New", original.subscription.url, "https://sub.example.com/new#"),
            listOf(original, unrelated),
        ) { target, isNew ->
            requested.add(target)
            if (isNew) SubscriptionUpdateResult(failureCount = 1) else SubscriptionUpdateResult(successCount = 1)
        }
        assertEquals(1, count)
        assertEquals(2, requested.size)
        assertEquals(original, requested.first())
        assertTrue(requested.last().subscription.remarks.isNotBlank())
    }

    @Test
    fun acceptsBase64WrappedJsonAndBomPrefixedLinks() {
        val json = """[{"remarks":"Auto","inbounds":[],"outbounds":[{"protocol":"freedom"}],"routing":{}}]"""
        assertEquals(json, AngConfigManager.unpackPayload("encoded") { "\uFEFF$json\r\n" })
        assertEquals(json, AngConfigManager.unpackPayload(json) { error("already decoded") })
        assertEquals("vless://test", AngConfigManager.unpackPayload("\uFEFF  vless://test ") { error("already decoded") })
    }

    companion object {
        // MMKV's lock, unlock and removeValuesForKeys are JNI methods. Inline mocks cannot
        // intercept them, whereas a subclass can override them without loading Android JNI.
        private fun storage(): MMKV =
            Mockito.mock(MMKV::class.java, Mockito.withSettings().mockMaker(MockMakers.SUBCLASS))

        private val main = storage()
        private val subs = storage()
        private val settings = storage()
        private val full = storage()
        private val raw = storage()
        private val affiliations = storage()

        @BeforeAll
        @JvmStatic
        fun initializeHandles() {
            mockStatic(MMKV::class.java).use {
                it.`when`<MMKV> { MMKV.mmkvWithID("MAIN", MMKV.MULTI_PROCESS_MODE) }.thenReturn(main)
                it.`when`<MMKV> { MMKV.mmkvWithID("SUB", MMKV.MULTI_PROCESS_MODE) }.thenReturn(subs)
                it.`when`<MMKV> { MMKV.mmkvWithID("SETTING", MMKV.MULTI_PROCESS_MODE) }.thenReturn(settings)
                it.`when`<MMKV> { MMKV.mmkvWithID("PROFILE_FULL_CONFIG", MMKV.MULTI_PROCESS_MODE) }.thenReturn(full)
                it.`when`<MMKV> { MMKV.mmkvWithID("SERVER_RAW", MMKV.MULTI_PROCESS_MODE) }.thenReturn(raw)
                it.`when`<MMKV> { MMKV.mmkvWithID("SERVER_AFF", MMKV.MULTI_PROCESS_MODE) }.thenReturn(affiliations)
                MmkvManager.decodeServerConfig("test-initialize")
                MmkvManager.decodeServerRaw("test-initialize")
                MmkvManager.decodeServerAffiliationInfo("test-initialize")
                MmkvManager.decodeSubscriptions()
                MmkvManager.decodeSettingsString("test-initialize")
            }
        }
    }
}
