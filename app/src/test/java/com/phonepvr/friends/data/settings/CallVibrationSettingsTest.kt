package com.phonepvr.friends.data.settings

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallVibrationSettingsTest {

    private val repo = SettingsRepository(RuntimeEnvironment.getApplication())

    @Test
    fun `both call vibrations are off until switched on, and each persists alone`() = runBlocking {
        val fresh = repo.settings.first()
        assertFalse(fresh.vibrateOnAnswer)
        assertFalse(fresh.vibrateOnEnd)

        repo.setVibrateOnAnswer(true)
        repo.settings.first().let {
            assertTrue(it.vibrateOnAnswer)
            assertFalse(it.vibrateOnEnd)
        }

        repo.setVibrateOnEnd(true)
        repo.setVibrateOnAnswer(false)
        repo.settings.first().let {
            assertFalse(it.vibrateOnAnswer)
            assertTrue(it.vibrateOnEnd)
        }
    }
}
