package com.watchbridge.filter

import com.watchbridge.filter.NotificationFilter.FilterMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFilterRulesTest {
    @Test fun emptyBlocklistAllowsEverything() = assertFalse(
        NotificationFilter.blocksApp(FilterMode.BLOCKLIST, "com.apple.MobileSMS", "", "")
    )

    @Test fun blocklistBlocksMatchingIdRegardlessOfCase() {
        assertTrue(NotificationFilter.blocksApp(FilterMode.BLOCKLIST, "com.Apple.MobileSMS", "", " com.apple.mobilesms "))
        assertFalse(NotificationFilter.blocksApp(FilterMode.BLOCKLIST, "com.apple.MobileMail", "", "com.apple.mobilesms"))
    }

    @Test fun emptyAllowlistAllowsEverything() = assertFalse(
        NotificationFilter.blocksApp(FilterMode.ALLOWLIST, "com.apple.MobileSMS", " , ", "")
    )

    @Test fun allowlistBlocksUnlistedAppsOnly() {
        assertTrue(NotificationFilter.blocksApp(FilterMode.ALLOWLIST, "com.apple.MobileMail", "com.apple.MobileSMS", ""))
        assertFalse(NotificationFilter.blocksApp(FilterMode.ALLOWLIST, "com.apple.MobileSMS", "com.apple.mobilesms", ""))
    }
}
