package com.flownotes.syncprobe

import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import java.util.UUID
import java.util.concurrent.TimeUnit

class ProbeActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var runId: EditText
    private lateinit var queue: Button
    private val workerManager by lazy { WorkManager.getInstance(this) }
    private val state by lazy { getSharedPreferences("synthetic-probe", MODE_PRIVATE) }

    private val consent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        try {
            val auth = Identity.getAuthorizationClient(this)
            showConsent(auth.getAuthorizationResultFromIntent(result.data).probeToken() != null)
        } catch (_: ApiException) {
            status.text = "Authorization was cancelled or failed."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val space = (20 * resources.displayMetrics.density).toInt()
            setPadding(space, space, space, space)
        }
        content.addView(TextView(this).apply {
            text = "Flow Notes Drive Probe\nUse the same dedicated test account selected on macOS."
            textSize = 20f
        })
        content.addView(Button(this).apply {
            text = "Grant Drive app data access"
            setOnClickListener { authorize() }
        })
        runId = EditText(this).apply {
            hint = "UUID printed on macOS"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(state.getString("run", null))
        }
        content.addView(runId)
        queue = Button(this).apply {
            text = "Queue background round trip"
            setOnClickListener { enqueue() }
        }
        content.addView(queue)
        status = TextView(this).apply {
            text = "Grant access, then enter the probe UUID to queue a background check."
            textSize = 16f
        }
        content.addView(status)
        val scroll = ScrollView(this).apply { addView(content) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bounds = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bounds.left, bounds.top, bounds.right, bounds.bottom)
            insets
        }
        setContentView(scroll)

        state.getString("job", null)?.let { observe(UUID.fromString(it)) }
    }

    override fun onStart() {
        super.onStart()
        visible = true
    }

    override fun onStop() {
        visible = false
        super.onStop()
    }

    private fun authorize() {
        Identity.getAuthorizationClient(this).authorize(driveAuthorization())
            .addOnSuccessListener(this) { result ->
                if (result.hasResolution()) {
                    val pending = result.pendingIntent ?: return@addOnSuccessListener
                    consent.launch(IntentSenderRequest.Builder(pending).build())
                } else {
                    showConsent(result.probeToken() != null)
                }
            }
            .addOnFailureListener(this) { error ->
                val code = (error as? ApiException)?.statusCode
                status.text = if (code == null) "Google Identity call failed." else "Google Identity status: $code."
            }
    }

    private fun showConsent(granted: Boolean) {
        status.text = if (granted) "Drive app data access granted." else "Exactly the drive.appdata scope is required."
    }

    private fun enqueue() {
        val id = parseRunId(runId.text.toString().trim())
        if (id == null) {
            runId.error = "Enter the UUID printed by macOS."
            return
        }
        val request = OneTimeWorkRequestBuilder<ProbeWorker>()
            .setInputData(workDataOf("run" to id.toString()))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(15, TimeUnit.SECONDS)
            .build()
        queue.isEnabled = false
        state.edit().putString("job", request.id.toString()).putString("run", id.toString()).apply()
        workerManager.enqueue(request)
        observe(request.id)
        moveTaskToBack(true)
    }

    private fun observe(id: UUID) {
        val info = workerManager.getWorkInfoByIdLiveData(id)
        info.observe(this) { job ->
            if (job != null) {
                queue.isEnabled = job.state.isFinished
                status.text = job.outputData.getString("outcome")
                    ?: "Worker: ${job.state}. Leave the app in the background until it finishes."
                if (job.state.isFinished) info.removeObservers(this)
            }
        }
    }

    internal companion object {
        @Volatile var visible = false
            private set
    }
}
