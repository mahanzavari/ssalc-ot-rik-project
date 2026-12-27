package com.example.myapplication

import com.example.myapplication.update.CheckStatus
import com.example.myapplication.update.UpdateRelease
import com.example.myapplication.update.UpdateRequirement
import com.example.myapplication.update.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    private val release = UpdateRelease(8, "2.0.0", 6, "lms-joiner-2.0.0.apk", "v2.0.0", "Changes")

    @Test
    fun usesVersionCodesAndTreatsSupportFloorAsInclusive() {
        assertEquals(UpdateRequirement.REQUIRED, release.requirement(5))
        assertEquals(UpdateRequirement.OPTIONAL, release.requirement(6))
        assertEquals(UpdateRequirement.OPTIONAL, release.requirement(7))
        assertEquals(UpdateRequirement.CURRENT, release.requirement(8))
        assertEquals(UpdateRequirement.CURRENT, release.requirement(9))
    }

    @Test
    fun offlineGateRequiresPreviouslyValidatedMandatoryMetadata() {
        val offline = UpdateState(5, null, check = CheckStatus.ERROR)
        assertFalse(offline.blocksDashboard)
        assertTrue(offline.copy(release = release).blocksDashboard)
        assertFalse(offline.copy(installedVersion = 8, release = release).blocksDashboard)
    }

    @Test
    fun optionalDismissalLastsUntilNextForegroundEntry() {
        val state = UpdateState(7, release, foreground = 1, dismissedIn = 1)
        assertFalse(state.showsOptional)
        val nextEntry = state.copy(foreground = 2, awaitingForegroundCheck = true)
        assertTrue(nextEntry.blocksDashboard)
        assertFalse(nextEntry.showsOptional)
        assertTrue(nextEntry.copy(awaitingForegroundCheck = false).showsOptional)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMinimumAboveReleaseCode() {
        release.copy(minimumSupportedVersionCode = 9)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsApkPathInMetadata() {
        release.copy(apkFileName = "../update.apk")
    }

    @Test
    fun constructsDownloadFromTheSameReleaseTag() {
        assertEquals(
            "https://github.com/mahanzavari/ssalc-ot-rik-project/releases/download/v2.0.0/lms-joiner-2.0.0.apk",
            release.apkUrl
        )
    }
}
