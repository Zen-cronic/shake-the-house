package com.kaungzinhein.shakethehouse.content

import android.util.Log
import com.kaungzinhein.shakethehouse.model.Vec3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider

/** Reads where the viewer's head is. Gives null when the headset does not report it. */
class HeadPose {
    private val provider: HMDTrackingProvider? =
        try {
            HMDTrackingProvider().also { Log.i(TAG, "Head tracking start: ${it.start()}, support: ${it.supportState}") }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Head tracking is not available", e)
            null
        }

    fun position(): Vec3? =
        try {
            provider?.latestData?.hmdPose?.position?.let { Vec3(it.x, it.y, it.z) }
        } catch (e: RuntimeException) {
            null
        }

    fun stop() {
        try {
            provider?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Head tracking did not stop cleanly", e)
        }
    }

    private companion object {
        const val TAG = "ShakeStage"
    }
}
