package com.example.cardtally.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RecordPhotoCaptureFlowTest {
    @Test
    fun requestsPermissionThenGrantedResultLaunchesCaptureAndKeepsSuccessfulPhoto() {
        val events = mutableListOf<String>()
        val flow = flow(
            events = events,
            createUri = { "photo://fresh" }
        )

        flow.requestCapture(hasCameraPermission = false) {
            events += "permission-requested"
        }
        assertEquals(listOf("permission-requested"), events)

        flow.onPermissionResult(granted = true)
        assertEquals(listOf("permission-requested", "camera:photo://fresh"), events)
        flow.onPermissionResult(granted = true)
        flow.onCameraResult(success = true)
        flow.onPermissionResult(granted = true)

        assertEquals(
            listOf("permission-requested", "camera:photo://fresh", "captured:photo://fresh"),
            events
        )
        assertNull(flow.pendingUri())
    }

    @Test
    fun deniedPermissionDoesNotCreatePhotoAndReportsDenial() {
        val events = mutableListOf<String>()
        val flow = flow(events, createUri = { error("must not create photo") })

        flow.requestCapture(hasCameraPermission = false) { events += "permission-requested" }
        flow.onPermissionResult(granted = false)

        assertEquals(listOf("permission-requested", "denied"), events)
    }

    @Test
    fun repeatedTapsRequestPermissionOnlyOnceAndRepeatedGrantDoesNotReplaceCaptureUri() {
        val events = mutableListOf<String>()
        var created = 0
        val flow = flow(events, createUri = { "photo://${++created}" })
        val requestPermission = { events += "permission-requested" }

        flow.requestCapture(hasCameraPermission = false, requestPermission = requestPermission)
        flow.requestCapture(hasCameraPermission = false, requestPermission = requestPermission)
        flow.onPermissionResult(granted = true)
        val firstUri = flow.pendingUri()
        flow.onPermissionResult(granted = true)

        assertEquals(1, created)
        assertEquals("photo://1", firstUri)
        assertEquals("photo://1", flow.pendingUri())
        assertEquals(
            listOf("permission-requested", "camera:photo://1"),
            events
        )
    }

    @Test
    fun restoredPermissionRequestRemainsGuardedButItsGrantCallbackCanStartCapture() {
        val events = mutableListOf<String>()
        val flow = flow(events, createUri = { "photo://restored-grant" })
        flow.restoreState(pendingUri = null, permissionRequestPending = true)

        flow.requestCapture(hasCameraPermission = false) {
            events += "duplicate-permission-request"
        }
        flow.onPermissionResult(granted = true)

        assertEquals(listOf("camera:photo://restored-grant"), events)
        assertEquals("photo://restored-grant", flow.pendingUri())
    }

    @Test
    fun permissionRequestFailureReportsUnavailableWithoutCreatingPhoto() {
        val events = mutableListOf<String>()
        var created = 0
        val flow = flow(events, createUri = { "photo://${++created}" })

        flow.requestCapture(hasCameraPermission = false) {
            throw SecurityException("permission launcher unavailable")
        }

        assertEquals(listOf("unavailable"), events)
        assertEquals(0, created)
        assertFalse(flow.permissionRequestPending())
        flow.requestCapture(hasCameraPermission = false) {
            events += "permission-requested-again"
        }
        flow.onPermissionResult(granted = true)
        assertEquals(
            listOf("unavailable", "permission-requested-again", "camera:photo://1"),
            events
        )
    }

    @Test
    fun photoTargetCreationFailureReportsUnavailableWithoutLaunchingCamera() {
        val events = mutableListOf<String>()
        val flow = flow(events, createUri = {
            throw SecurityException("provider denied URI")
        })

        flow.requestCapture(hasCameraPermission = true) {}

        assertEquals(listOf("unavailable"), events)
        assertNull(flow.pendingUri())
    }

    @Test
    fun cameraLaunchFailureDeletesOnlyItsTemporaryPhoto() {
        val events = mutableListOf<String>()
        var created = 0
        var launchCount = 0
        val flow = flow(events, createUri = { "photo://${++created}" }, launch = { uri ->
            launchCount++
            if (launchCount == 1) throw SecurityException("camera launch rejected")
            events += "camera:$uri"
        })

        flow.requestCapture(hasCameraPermission = true) {}

        assertEquals(listOf("deleted:photo://1", "unavailable"), events)
        assertNull(flow.pendingUri())
        flow.requestCapture(hasCameraPermission = true) {}

        assertEquals("photo://2", flow.pendingUri())
        assertEquals(
            listOf("deleted:photo://1", "unavailable", "camera:photo://2"),
            events
        )
    }

    @Test
    fun cameraCancellationDeletesPendingPhotoButSuccessDoesNot() {
        val events = mutableListOf<String>()
        val flow = flow(events, createUri = { "photo://temporary" })

        flow.requestCapture(hasCameraPermission = true) {}
        flow.onCameraResult(success = false)
        assertEquals(listOf("camera:photo://temporary", "deleted:photo://temporary"), events)

        flow.requestCapture(hasCameraPermission = true) {}
        flow.onCameraResult(success = true)
        assertEquals(
            listOf(
                "camera:photo://temporary",
                "deleted:photo://temporary",
                "camera:photo://temporary",
                "captured:photo://temporary"
            ),
            events
        )
    }

    @Test
    fun restoredPendingPhotoIsResolvedByCameraResultAfterRecreation() {
        val events = mutableListOf<String>()
        val recreatedFlow = flow(events, createUri = { error("must use restored URI") })
        recreatedFlow.restoreState("photo://restored", permissionRequestPending = false)
        recreatedFlow.requestCapture(hasCameraPermission = true) {
            events += "must-not-request-permission"
        }

        recreatedFlow.onCameraResult(success = false)

        assertEquals(listOf("deleted:photo://restored"), events)
        assertNull(recreatedFlow.pendingUri())
    }

    @Test
    fun saveRemovesOnlyOldPhotosExplicitlyOmittedAndAbandonRemovesOnlyNewPhotos() {
        assertEquals(
            listOf("photo://removed-old"),
            RecordPhotoAttachmentChanges.removedAfterSave(
                existing = listOf("photo://kept-old", "photo://removed-old"),
                current = listOf("photo://kept-old", "photo://new")
            )
        )
        assertEquals(
            listOf("photo://new"),
            RecordPhotoAttachmentChanges.unsavedForAbandon(
                saved = listOf("photo://kept-old"),
                current = listOf("photo://kept-old", "photo://new")
            )
        )
    }

    private fun flow(
        events: MutableList<String>,
        createUri: () -> String,
        launch: (String) -> Unit = { events += "camera:$it" }
    ) = RecordPhotoCaptureFlow(
        createPhotoUri = createUri,
        launchCamera = launch,
        deletePhotoUri = { events += "deleted:$it" },
        onPhotoCaptured = { events += "captured:$it" },
        onUnavailable = { events += "unavailable" },
        onPermissionDenied = { events += "denied" }
    )
}
