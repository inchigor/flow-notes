package com.flownotes.syncprobe

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.tasks.Tasks
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

class ExpiryProbeWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val mode = inputData.getString("mode") ?: return Result.failure()
        val state = applicationContext.getSharedPreferences("expiry-probe", Context.MODE_PRIVATE)
        val token = try {
            val client = Identity.getAuthorizationClient(applicationContext)
            Tasks.await(client.authorize(driveAuthorization()), 30, TimeUnit.SECONDS).probeToken()
                ?: return outcome(false, "Consent required")
        } catch (_: Exception) {
            return outcome(false, "Silent authorization failed")
        }
        try {
            // An exact random filename search exercises the live token without writing any remote data.
            check(!ProbeDrive(token, UUID.randomUUID()).verify(Writer.MACOS))
        } catch (_: Exception) {
            return outcome(false, "Drive token check failed")
        }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
        val boot = android.provider.Settings.Global.getInt(
            applicationContext.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1,
        )
        return when (mode) {
            "baseline" -> {
                val saved = state.edit().putString("fingerprint", fingerprint)
                    .putInt("boot", boot).putLong("time", System.currentTimeMillis()).commit()
                outcome(saved, if (saved) "Baseline authorized" else "Could not save baseline")
            }
            "reboot" -> {
                val before = state.getInt("boot", -1)
                val rebooted = before >= 0 && boot > before
                outcome(rebooted, if (rebooted) "Silent Drive access after reboot" else "Reboot not observed")
            }
            "expiry" -> {
                val prior = state.getString("fingerprint", null)
                val elapsed = System.currentTimeMillis() - state.getLong("time", Long.MAX_VALUE)
                val renewed = prior != null && prior != fingerprint && elapsed >= TimeUnit.MINUTES.toMillis(65)
                state.edit().clear().apply()
                outcome(renewed, if (renewed) "Distinct silent token after natural expiry interval" else "Natural renewal not demonstrated")
            }
            else -> outcome(false, "Unknown probe mode")
        }
    }

    private fun outcome(ok: Boolean, message: String): Result {
        val data = workDataOf("outcome" to message)
        return if (ok) Result.success(data) else Result.failure(data)
    }
}
