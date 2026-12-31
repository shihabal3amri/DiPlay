package com.shilapi.xcertplay.update

import android.content.Context
import android.os.Bundle
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class UpdateChannelTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var originalMetaData: Bundle? = null

    @Before fun saveMetaData() {
        originalMetaData = appInfo().metaData
    }

    @After fun clear() {
        UpdateChannelStore.clearForTest(context)
        appInfo().metaData = originalMetaData
    }

    @Test fun unmarkedBuildDefaultsToBetaAndManualStableChoicePersists() {
        appInfo().metaData = null
        assertEquals(UpdateChannel.BETA, UpdateChannelStore.load(context))

        UpdateChannelStore.save(context, UpdateChannel.STABLE)

        assertEquals(UpdateChannel.STABLE, UpdateChannelStore.load(context))
        assertEquals(UpdateChannel.STABLE, UpdateChannelStore.selected(context))
    }

    @Test fun theBuildManifestProvidesTheDefaultUntilTheUserChooses() {
        appInfo().metaData = Bundle().apply {
            putString(UpdateChannelStore.BUILD_CHANNEL_META_DATA, "beta")
        }

        assertEquals(UpdateChannel.BETA, UpdateChannelStore.load(context))
        assertEquals(null, UpdateChannelStore.selected(context))

        UpdateChannelStore.save(context, UpdateChannel.STABLE)
        assertEquals(UpdateChannel.STABLE, UpdateChannelStore.load(context))
    }

    @Test fun alphaBuildDefaultsToAlphaUntilTheUserChooses() {
        appInfo().metaData = Bundle().apply {
            putString(UpdateChannelStore.BUILD_CHANNEL_META_DATA, "alpha")
        }

        assertEquals(UpdateChannel.ALPHA, UpdateChannelStore.load(context))
        assertEquals(null, UpdateChannelStore.selected(context))

        UpdateChannelStore.save(context, UpdateChannel.BETA)
        assertEquals(UpdateChannel.BETA, UpdateChannelStore.load(context))
    }

    @Test fun channelsUseTheirOwnSecurityCheckWithoutClientIdsInTheUrl() {
        for (channel in UpdateChannel.entries) {
            val url = java.net.URI(UpdateClient.securityCheckUrl(channel))
            assertEquals("/api/v2/apps/diplay/android/${channel.apiName}/check", url.path)
            assertNull(url.rawQuery)
        }
    }

    private fun appInfo() = requireNotNull(
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName)?.applicationInfo,
    )
}
