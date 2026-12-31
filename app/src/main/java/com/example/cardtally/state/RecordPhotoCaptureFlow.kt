package com.example.cardtally.state

/**
 * Coordinates the app-owned parts of the camera flow; Android permission/activity
 * launchers remain supplied by the Fragment and are replaceable in JVM tests.
 */
internal class RecordPhotoCaptureFlow(
    private val createPhotoUri: () -> String,
    private val launchCamera: (String) -> Unit,
    private val deletePhotoUri: (String) -> Unit,
    private val onPhotoCaptured: (String) -> Unit,
    private val onUnavailable: () -> Unit,
    private val onPermissionDenied: () -> Unit
) {
    private var pendingPhotoUri: String? = null
    private var permissionRequestPending = false

    fun requestCapture(hasCameraPermission: Boolean, requestPermission: () -> Unit) {
        if (pendingPhotoUri != null || permissionRequestPending) return
        if (hasCameraPermission) {
            startCapture()
            return
        }
        permissionRequestPending = true
        try {
            requestPermission()
        } catch (_: Exception) {
            permissionRequestPending = false
            onUnavailable()
        }
    }

    fun onPermissionResult(granted: Boolean) {
        if (!permissionRequestPending) return
        permissionRequestPending = false
        if (granted) startCapture() else onPermissionDenied()
    }

    fun onCameraResult(success: Boolean) {
        val uri = pendingPhotoUri ?: return
        pendingPhotoUri = null
        if (success) onPhotoCaptured(uri) else safelyDelete(uri)
    }

    fun pendingUri(): String? = pendingPhotoUri

    fun permissionRequestPending(): Boolean = permissionRequestPending

    fun restoreState(uri: String?, permissionRequestPending: Boolean) {
        pendingPhotoUri = uri
        this.permissionRequestPending = permissionRequestPending
    }

    private fun startCapture() {
        if (pendingPhotoUri != null) return
        var uri: String? = null
        try {
            uri = createPhotoUri()
            pendingPhotoUri = uri
            launchCamera(uri)
        } catch (_: Exception) {
            pendingPhotoUri = null
            uri?.let(::safelyDelete)
            onUnavailable()
        }
    }

    private fun safelyDelete(uri: String) {
        try {
            deletePhotoUri(uri)
        } catch (_: Exception) {
            // Cleanup is best effort; a provider failure must not crash the form.
        }
    }
}

/** URI deletion policy shared by save and abandon paths. */
internal object RecordPhotoAttachmentChanges {
    fun removedAfterSave(existing: List<String>, current: List<String>): List<String> {
        val retained = current.toSet()
        return existing.filterNot { it in retained }
    }

    fun unsavedForAbandon(saved: List<String>, current: List<String>): List<String> {
        val persisted = saved.toSet()
        return current.filterNot { it in persisted }
    }
}
