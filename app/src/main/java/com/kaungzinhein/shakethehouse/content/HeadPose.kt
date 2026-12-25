package com.kaungzinhein.shakethehouse.content

import android.util.Log
import com.kaungzinhein.shakethehouse.model.Vec3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider

/** Reads where the viewer's head is. Gives null until the headset has reported a real pose. */
class HeadPose {
    private var provider: HMDTrackingProvider? = null

    fun start() {
        if (provider != null) return
        provider = try {
            HMDTrackingProvider().also { Log.i(TAG, "Head tracking start: ${it.start()}, support: ${it.supportState}") }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Head tracking is not available", e)
            null
        }
    }

    /** The provider answers with an all-zero position before its first real reading, which is not a head pose. */
    fun position(): Vec3? =
        try {
            provider?.latestData?.hmdPose?.position
                ?.let { Vec3(it.x, it.y, it.z) }
                ?.takeIf { it != Vec3.ZERO && it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }
        } catch (e: RuntimeException) {
            null
        }

    fun stop() {
        try {
            provider?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Head tracking did not stop cleanly", e)
        }
        provider = null
    }

    private companion object {
        const val TAG = "ShakeStage"
    }
}
