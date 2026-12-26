package com.v2ray.ang.ui.main

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.GroupMapItem
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.ServersCache
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BomberGroupPolicyTest {
    private val default = GroupMapItem(id = "default", remarks = "Default")
    private val imported = GroupMapItem(id = "sub", remarks = "import sub")

    @Test
    fun emptyDefaultGroupIsHiddenOnceASubscriptionHasServers() {
        val counts = mapOf("default" to 0, "sub" to 27)
        assertEquals(listOf(imported), visibleGroups(listOf(default, imported)) { counts.getValue(it) })
    }

    @Test
    fun allGroupsStayVisibleWhileNoneHasServers() {
        assertEquals(listOf(default, imported), visibleGroups(listOf(default, imported)) { 0 })
    }

    @Test
    fun groupsWithServersAreAllKept() {
        assertEquals(listOf(default, imported), visibleGroups(listOf(default, imported)) { 1 })
    }

    @Test
    fun importedSubscriptionIsTheIdThatWasNotThereBefore() {
        assertEquals("sub", newlyImportedSubscriptionId(before = listOf("default"), after = listOf("default", "sub")))
        assertNull(newlyImportedSubscriptionId(before = listOf("default", "sub"), after = listOf("default", "sub")))
    }

    @Test
    fun selectionKeepsAValidChoiceAndFallsBackToTheFirstServer() {
        val servers = listOf("a", "b")
        assertEquals("b", resolveSelectedServer("b", servers) { error("already loaded") })
        assertEquals("a", resolveSelectedServer(null, servers) { false })
        assertEquals("a", resolveSelectedServer(" ", servers) { true })
        assertEquals("a", resolveSelectedServer("gone", servers) { false })
        assertEquals("x", resolveSelectedServer("x", servers) { it == "x" })
        assertNull(resolveSelectedServer(null, emptyList()) { false })
        assertNull(resolveSelectedServer("gone", emptyList()) { false })
    }

    @Test
    fun manualImportsSurviveTheNextSubscriptionRefresh() {
        assertEquals(AppConfig.DEFAULT_SUBSCRIPTION_ID, manualImportGroup("remote", "https://example.com/sub"))
        assertEquals(AppConfig.DEFAULT_SUBSCRIPTION_ID, manualImportGroup("", null))
        assertEquals("manual", manualImportGroup("manual", ""))
        assertEquals("manual", manualImportGroup("manual", " "))
    }

    @Test
    fun locatingAManualServerUsesTheDefaultTabEvenWithAllServersHidden() {
        val manual = default.copy(id = AppConfig.DEFAULT_SUBSCRIPTION_ID)
        val all = default.copy(id = "")
        assertEquals(manual.id, locateServerGroup("", listOf(imported, manual)))
        assertEquals(imported.id, locateServerGroup("sub", listOf(imported, manual)))
        assertEquals("", locateServerGroup("", listOf(imported, all)))
        assertNull(locateServerGroup("missing", listOf(imported)))
        assertNull(locateServerGroup("", emptyList()))
    }

    @Test
    fun dragMovesByGuidAndRejectsStaleOrFilteredRows() {
        val servers = listOf("c", "a", "b").map { id ->
            ServersCache(id, ProfileItem(configType = EConfigType.NAIVE, remarks = id, server = "example.com"))
        }
        val state = ServerGroupUiState(servers, servers.map { buildServerRowUiModel(it, "") })
        val moved = requireNotNull(state.reordered("a", "c"))
        assertEquals(listOf("a", "c", "b"), moved.rows.map { it.guid })
        assertEquals(moved.servers.map { it.guid }, moved.rows.map { it.guid })
        assertEquals(listOf("c", "a", "b"), state.servers.map { it.guid })
        assertNull(state.reordered("a", "a"))
        assertNull(state.reordered("gone", "b"))
        assertNull(state.reordered("a", "gone"))
        assertNull(state.copy(appliedQuery = "a").reordered("a", "b"))
        assertNull(ServerGroupUiState().reordered("a", "b"))
        assertNull(state.copy(rows = emptyList()).reordered("a", "b"))
    }

    @Test
    fun naiveAddressNeverDisplaysThePrivateImportDescription() {
        val profile = ProfileItem(configType = EConfigType.NAIVE, server = "example.com", description = "private")
        assertEquals("example.com", buildServerRowUiModel(ServersCache("a", profile), "").statistics)
        assertEquals("", buildServerRowUiModel(ServersCache("a", profile.copy(server = null)), "").statistics)
    }
}
