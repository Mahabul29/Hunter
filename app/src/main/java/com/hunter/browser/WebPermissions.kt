package com.hunter.browser

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Asks the user before a website gets the camera, microphone or location.
 * Create it as a property of the activity, so it is registered in time.
 */
class WebPermissions(private val activity: AppCompatActivity) {

    private var pending: ((Boolean) -> Unit)? = null

    private val launcher = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val done = pending
        pending = null
        done?.invoke(results.values.any { it })
    }

    fun onPermissionRequest(request: PermissionRequest) {
        val prefs = Prefs.get(activity)
        val resources = mutableListOf<String>()
        val android = mutableListOf<String>()
        val names = mutableListOf<String>()
        for (resource in request.resources) {
            if (resource == PermissionRequest.RESOURCE_VIDEO_CAPTURE &&
                prefs.getBoolean(Prefs.CAMERA, true)
            ) {
                resources.add(resource)
                android.add(Manifest.permission.CAMERA)
                names.add(activity.getString(R.string.site_camera))
            } else if (resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE &&
                prefs.getBoolean(Prefs.MICROPHONE, true)
            ) {
                resources.add(resource)
                android.add(Manifest.permission.RECORD_AUDIO)
                names.add(activity.getString(R.string.site_microphone))
            }
        }
        if (resources.isEmpty()) {
            request.deny()
            return
        }
        ask(request.origin.host.orEmpty(), names.joinToString(), android) { allowed ->
            // Only hand over what Android has actually granted.
            val granted = resources.filterIndexed { i, _ -> has(android[i]) }
            if (allowed && granted.isNotEmpty()) request.grant(granted.toTypedArray())
            else request.deny()
        }
    }

    fun onLocationRequest(origin: String, callback: GeolocationPermissions.Callback) {
        if (!Prefs.get(activity).getBoolean(Prefs.LOCATION, true)) {
            callback.invoke(origin, false, false)
            return
        }
        ask(
            Uri.parse(origin).host.orEmpty(),
            activity.getString(R.string.site_location),
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        ) { allowed -> callback.invoke(origin, allowed, false) }
    }

    private fun has(permission: String) =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    private fun ask(host: String, what: String, needed: List<String>, done: (Boolean) -> Unit) {
        if (pending != null) {
            done(false)
            return
        }
        pending = done
        fun refuse() {
            pending = null
            done(false)
        }
        MaterialAlertDialogBuilder(activity)
            .setMessage(activity.getString(R.string.site_wants, host, what))
            .setNegativeButton(R.string.block) { _, _ -> refuse() }
            .setOnCancelListener { refuse() }
            .setPositiveButton(R.string.allow) { _, _ ->
                if (needed.all { has(it) }) {
                    pending = null
                    done(true)
                } else {
                    launcher.launch(needed.toTypedArray())
                }
            }
            .show()
    }
}
