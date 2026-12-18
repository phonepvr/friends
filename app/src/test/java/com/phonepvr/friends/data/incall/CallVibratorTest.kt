package com.phonepvr.friends.data.incall

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Vibrator
import com.phonepvr.friends.domain.incall.CallBuzz
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallVibratorTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the app declares VIBRATE, without which every buzz would throw`() {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        assertTrue(info.requestedPermissions.orEmpty().contains(Manifest.permission.VIBRATE))
    }

    @Test
    fun `a buzz reaches the vibrator`() {
        @Suppress("DEPRECATION")
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        CallVibrator(context).play(CallBuzz.ENDED)
        assertTrue(shadowOf(vibrator).isVibrating)
    }
}
