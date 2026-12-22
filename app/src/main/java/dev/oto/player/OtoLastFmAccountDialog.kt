package dev.oto.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

/** User-initiated approval only. No account password or live scrobbles. */
class OtoLastFmAccountDialog(private val activity: Activity, private val onModeChanged: () -> Unit) {
    private val store = OtoLastFmAccountStore(activity.applicationContext)
    private var busy = false
    private var pending: Pending? = null

    private class Pending(val apiKey: String, val secret: String, val token: String)

    private fun toast(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    private fun alive(): Boolean = !activity.isDestroyed && !activity.isFinishing

    fun open(custom: Boolean = false) {
        if (busy) {
            toast("Please wait...")
            return
        }
        busy = true
        Thread {
            val result = runCatching { store.load() }
            activity.runOnUiThread {
                busy = false
                if (!alive()) return@runOnUiThread
                result.fold(
                    onSuccess = { account ->
                        when {
                            account != null -> connected(account)
                            pending != null -> approval()
                            custom -> credentials()
                            BuildConfig.OTO_LASTFM_API_KEY.isNotBlank() &&
                                BuildConfig.OTO_LASTFM_SHARED_SECRET.isNotBlank() -> bundled()
                            else -> credentials()
                        }
                    },
                    onFailure = {
                        AlertDialog.Builder(activity)
                            .setTitle("Last.fm")
                            .setMessage("Stored account cannot be opened. Remove the local credentials and connect again?")
                            .setPositiveButton("Remove") { _, _ -> removeAccount() }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                )
            }
        }.start()
    }

    private fun bundled() {
        AlertDialog.Builder(activity)
            .setTitle("Connect Last.fm")
            .setMessage("Authorize OTO using your Last.fm account.")
            .setPositiveButton("Authorize") { _, _ ->
                begin(BuildConfig.OTO_LASTFM_API_KEY, BuildConfig.OTO_LASTFM_SHARED_SECRET)
            }
            .setNeutralButton("Own API keys") { _, _ -> credentials() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun credentials() {
        val fields = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(hintText: String): EditText = EditText(activity).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            setSingleLine(true)
            fields.addView(this)
        }
        val api = field("API key")
        val secret = field("Shared secret")

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Connect Last.fm")
            .setMessage("Enter your Last.fm API account details. Your Last.fm password is not needed.")
            .setView(fields)
            .setPositiveButton("Authorize", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val key = api.text.toString().trim()
            val privateKey = secret.text.toString().trim()
            val hex = Regex("[0-9a-fA-F]{32}")
            if (!key.matches(hex) || !privateKey.matches(hex)) {
                toast("Both values must be 32 hexadecimal characters")
                return@setOnClickListener
            }
            api.text.clear()
            secret.text.clear()
            dialog.dismiss()
            begin(key, privateKey)
        }
        dialog.setOnDismissListener {
            api.text.clear()
            secret.text.clear()
        }
    }

    private fun begin(apiKey: String, secret: String) {
        if (busy) return
        busy = true
        toast("Requesting approval...")
        Thread {
            val result = OtoLastFmClient(apiKey, secret).requestToken()
            activity.runOnUiThread {
                busy = false
                if (!alive()) return@runOnUiThread
                when (result) {
                    is OtoLastFmClient.AuthResult.Token -> {
                        val request = Pending(apiKey, secret, result.value)
                        pending = request
                        launchApproval(request)
                    }
                    else -> toast(errorText(result))
                }
            }
        }.start()
    }

    private fun launchApproval(request: Pending) {
        val url = OtoLastFmClient(request.apiKey, request.secret).authorizationUrl(request.token)
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            toast("Approve OTO on Last.fm, then return to Account")
        } catch (_: Exception) {
            toast("No browser available. Install a browser and try again.")
        }
    }

    private fun approval() {
        val request = pending ?: return
        AlertDialog.Builder(activity)
            .setTitle("Complete connection")
            .setMessage("Approve OTO in the Last.fm browser page first. Then return here and select Finish.")
            .setPositiveButton("Finish") { _, _ -> finish(request) }
            .setNeutralButton("Open browser") { _, _ -> launchApproval(request) }
            .setNegativeButton("Cancel request") { _, _ -> pending = null }
            .show()
    }

    private fun finish(request: Pending) {
        if (busy) return
        busy = true
        toast("Checking authorization...")
        Thread {
            val result = OtoLastFmClient(request.apiKey, request.secret)
                .requestSession(request.token)
            val stored = if (result is OtoLastFmClient.AuthResult.Session) {
                runCatching {
                    store.save(OtoLastFmAccount(
                        result.username, request.apiKey, request.secret, result.key
                    ))
                }.isSuccess
            } else false
            activity.runOnUiThread {
                busy = false
                if (!alive()) return@runOnUiThread
                when {
                    stored -> {
                        pending = null
                        toast("Last.fm connected. Enable Scrobbling in Last.fm.")
                        open()
                    }
                    result is OtoLastFmClient.AuthResult.Session -> {
                        pending = null
                        toast("Could not save credentials. Please connect again.")
                    }
                    result is OtoLastFmClient.AuthResult.Error && result.code in listOf(4, 15) -> {
                        pending = null
                        toast("Request expired or invalid. Please connect again.")
                    }
                    else -> toast(errorText(result))
                }
            }
        }.start()
    }

    private fun connected(account: OtoLastFmAccount) {
        AlertDialog.Builder(activity)
            .setTitle("Last.fm connected")
            .setMessage("Connected as ${account.username}\nEnable Scrobbling for automatic uploads.")
            .setPositiveButton("Done", null)
            .setNeutralButton("Disconnect") { _, _ ->
                AlertDialog.Builder(activity)
                    .setTitle("Disconnect Last.fm?")
                    .setMessage("Remove credentials from OTO. You can also revoke access in your Last.fm account settings.")
                    .setPositiveButton("Remove") { _, _ -> removeAccount() }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .show()
    }

    private fun removeAccount() {
        if (busy) return
        busy = true
        pending = null
        OtoLiveScrobbling.disable(activity)
        onModeChanged()
        Thread {
            val result = runCatching { store.clear() }
            activity.runOnUiThread {
                busy = false
                if (alive()) toast(if (result.isSuccess) "Local credentials removed" else "Could not remove credentials")
            }
        }.start()
    }

    private fun errorText(result: OtoLastFmClient.AuthResult): String =
        when (result) {
            is OtoLastFmClient.AuthResult.Error -> when (result.code) {
                14 -> "Not approved yet. Open the browser and allow OTO."
                10 -> "Invalid API key."
                13 -> "Invalid signature. Check your shared secret."
                else -> "Last.fm error ${result.code}"
            }
            else -> "Last.fm unavailable. Please try again."
        }
}
