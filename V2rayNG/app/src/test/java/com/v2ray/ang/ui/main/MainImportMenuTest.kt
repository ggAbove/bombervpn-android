package com.v2ray.ang.ui.main

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MainImportMenuTest {
    @Test
    fun naiveCanShareALinkButCannotEditOrExportAnXrayConfig() {
        val sharing = listOf(ServerMenuAction.ShareQRCode, ServerMenuAction.ShareClipboard)
        assertEquals(sharing, serverMenuActions(EConfigType.NAIVE, includeManagementActions = false))
        assertEquals(sharing + ServerMenuAction.Delete, serverMenuActions(EConfigType.NAIVE, includeManagementActions = true))
    }


    @Test
    fun regularShareMenuContainsOnlyShareActions() {
        val expected = listOf(
            ServerMenuAction.ShareQRCode,
            ServerMenuAction.ShareClipboard,
            ServerMenuAction.ShareFullContent,
        )
        assertEquals(expected, serverMenuActions(type = EConfigType.VLESS, includeManagementActions = false))
    }

    @Test
    fun regularMoreMenuContainsEveryActionInDisplayOrder() {
        assertEquals(
            ServerMenuAction.entries,
            serverMenuActions(type = EConfigType.VLESS, includeManagementActions = true),
        )
    }

    @Test
    fun complexShareMenuContainsOnlyFullContent() {
        assertEquals(
            listOf(ServerMenuAction.ShareFullContent),
            serverMenuActions(type = EConfigType.CUSTOM, includeManagementActions = false),
        )
    }

    @Test
    fun complexMoreMenuRetainsManagementActions() {
        val expected = listOf(
            ServerMenuAction.ShareFullContent,
            ServerMenuAction.Edit,
            ServerMenuAction.Delete,
        )
        assertEquals(expected, serverMenuActions(type = EConfigType.CUSTOM, includeManagementActions = true))
    }
}
