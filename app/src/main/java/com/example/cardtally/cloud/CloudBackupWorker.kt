package com.example.cardtally.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import java.io.IOException

internal class WifiRequiredException : IOException()
internal object CloudNetwork {
    fun isWifi(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

class CloudBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    @Volatile private var operation: CloudBackupManager? = null
    override fun onStopped() { operation?.cancel(); super.onStopped() }
    override fun doWork(): Result {
        var trace: CloudDiagnosticTrace? = null
        return try {
            val config = CloudSettings.active(applicationContext) ?: return Result.success()
            if (!config.automatic) return Result.success()
            trace = CloudDiagnosticTrace.start(DiagnosticEvent.CLOUD_AUTOMATIC)
            val gate = {
                if (isStopped) throw InterruptedException()
                if (!CloudNetwork.isWifi(applicationContext)) throw WifiRequiredException()
            }
            gate()
            trace?.step(DiagnosticEvent.CLOUD_STAGE_FILE)
            operation = CloudBackupManager(applicationContext, config, gate, trace = trace)
            val changed = requireNotNull(operation).backup(true)
            CloudSettings.status(applicationContext, if (requireNotNull(operation).cleanupWarning) "success_cleanup" else if (changed) "success" else "unchanged")
            trace?.finish(DiagnosticOutcome.SUCCEEDED)
            Result.success()
        } catch (error: WifiRequiredException) {
            trace?.finish(DiagnosticOutcome.REJECTED, error)
            CloudSettings.status(applicationContext, "waiting_wifi"); Result.retry()
        } catch (error: Exception) {
            (trace ?: CloudDiagnosticTrace.start(DiagnosticEvent.CLOUD_AUTOMATIC))?.finish(
                if (isStopped || error is InterruptedException) DiagnosticOutcome.CANCELLED else DiagnosticOutcome.FAILED,
                error
            )
            CloudSettings.status(applicationContext, "failed")
            if (error is IllegalArgumentException || (error is CloudHttpException && error.status in listOf(400, 401, 403))) Result.failure()
            else Result.retry()
        } finally { operation?.close(); operation = null }
    }
}
