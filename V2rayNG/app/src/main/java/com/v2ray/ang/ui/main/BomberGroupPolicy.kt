package com.v2ray.ang.ui.main

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.GroupMapItem

/**
 * Group tabs a customer should see. Groups without a single server (the built-in "Default" one
 * right after a subscription import) only confuse people, so they stay hidden while any other
 * group has servers. When nothing has servers the list is returned as is so the UI is never blank.
 */
internal fun visibleGroups(groups: List<GroupMapItem>, serverCount: (String) -> Int): List<GroupMapItem> {
    val nonEmpty = groups.filter { serverCount(it.id) > 0 }
    return if (nonEmpty.isEmpty()) groups else nonEmpty
}

/** The subscription a batch import just created, if any: the first id that was not there before. */
internal fun newlyImportedSubscriptionId(before: Collection<String>, after: List<String>): String? {
    val known = before.toHashSet()
    return after.firstOrNull { it !in known }
}

/** Browsing a different group must never switch a valid selection, even after a refresh. */
internal fun resolveSelectedServer(
    current: String?,
    loadedGuids: List<String>,
    isAvailableElsewhere: (String) -> Boolean,
): String? = current?.takeIf { it.isNotBlank() && (it in loadedGuids || isAvailableElsewhere(it)) }
    ?: loadedGuids.firstOrNull()

/** Manually imported servers use a blank subscription ID but live in the Default tab. */
internal fun locateServerGroup(subscriptionId: String, groups: List<GroupMapItem>): String? {
    val target = subscriptionId.ifEmpty { AppConfig.DEFAULT_SUBSCRIPTION_ID }
    return when {
        groups.any { it.id == target } -> target
        groups.any { it.id.isEmpty() } -> ""
        else -> null
    }
}

/** Downloads replace a remote group, so never put a manually imported link in one. */
internal fun manualImportGroup(current: String, subscriptionUrl: String?): String =
    if (current.isBlank() || !subscriptionUrl.isNullOrBlank()) AppConfig.DEFAULT_SUBSCRIPTION_ID else current
