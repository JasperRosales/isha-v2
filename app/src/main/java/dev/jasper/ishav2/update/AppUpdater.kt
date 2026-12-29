package dev.jasper.ishav2.update

import android.content.Context
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import dev.jasper.ishav2.BuildConfig
import dev.jasper.ishav2.util.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val version: String) : UpdateStatus
    data class Downloading(val version: String, val percent: Int) : UpdateStatus
    data class Installing(val version: String) : UpdateStatus
    data class Failed(val message: String) : UpdateStatus
}

/**
 * Keeps isha up to date from its GitHub Releases. [UpdateWorker] looks for a new version
 * and downloads it on Wi-Fi; one tap on the notification, or in Settings, installs it.
 * Android itself refuses an APK that isn't signed with the key of the installed app.
 */
class AppUpdater(
    private val context: Context,
    private val notifier: Notifier,
    private val releases: ReleaseClient = ReleaseClient()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One check, download or install at a time. */
    private val lock = Mutex()
    private val folder = File(context.cacheDir, "updates")

    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val status = _status.asStateFlow()

    fun check() = run(notify = false) { findNewer() }

    /** Downloads the newest version unless that's done already, then installs it. */
    fun update() = run(notify = true) {
        val release = findNewer() ?: return@run
        install(release.version, download(release, showProgress = true))
    }

    /** For [UpdateWorker]: announces a new version, already downloaded when on Wi-Fi. */
    suspend fun checkInBackground() = lock.withLock {
        try {
            val release = findNewer() ?: return@withLock
            val metered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
            if (!metered) download(release, showProgress = false)
            _status.value = UpdateStatus.Available(release.version)
            notifier.postUpdateAvailable(release.version)
        } catch (error: Exception) {
            _status.value = UpdateStatus.Idle
            throw error
        }
    }

    /** What Android's installer reported, passed on by [UpdateReceiver]. */
    fun onInstallResult(version: String, code: Int, message: String?) {
        when (code) {
            PackageInstaller.STATUS_SUCCESS -> Unit // This process is being replaced.
            // Android is asking, or the user said no: either way it can be tapped again.
            PackageInstaller.STATUS_PENDING_USER_ACTION, PackageInstaller.STATUS_FAILURE_ABORTED -> {
                notifier.cancelUpdate()
                _status.value = UpdateStatus.Available(version)
            }
            else -> fail(message ?: "Android could not install the update.", notify = true)
        }
    }

    /** The new version is running: drop its APK. */
    fun onUpdated() {
        folder.deleteRecursively()
        notifier.postUpdated(BuildConfig.VERSION_NAME)
    }

    private fun run(notify: Boolean, block: () -> Unit) {
        scope.launch {
            lock.withLock {
                try {
                    block()
                } catch (error: Exception) {
                    fail(error.message ?: "The update failed.", notify)
                }
            }
        }
    }

    private fun fail(message: String, notify: Boolean) {
        _status.value = UpdateStatus.Failed(message)
        if (notify) notifier.postUpdateFailed(message)
    }

    private fun findNewer(): AppRelease? {
        _status.value = UpdateStatus.Checking
        val latest = releases.latest()
        val newer = latest.takeIf { ReleaseClient.isNewer(it.version, BuildConfig.VERSION_NAME) }
        _status.value = newer?.let { UpdateStatus.Available(it.version) } ?: UpdateStatus.UpToDate
        return newer
    }

    private fun download(release: AppRelease, showProgress: Boolean): File {
        val apk = File(folder, "isha-${release.version}.apk")
        // An older download that was never installed.
        folder.listFiles()?.filter { it != apk }?.forEach { it.delete() }
        folder.mkdirs()
        releases.download(release, apk) { percent ->
            _status.value = UpdateStatus.Downloading(release.version, percent)
            if (showProgress) notifier.postUpdateProgress(release.version, percent)
        }
        return apk
    }

    private fun install(version: String, apk: File) {
        _status.value = UpdateStatus.Installing(version)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // Android 12+ lets an app that may install apps update itself without asking again.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite(apk.name, 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                session.commit(UpdateReceiver.resultIntent(context, id, version).intentSender)
            }
        } catch (error: IOException) {
            installer.abandonSession(id)
            throw error
        }
    }
}
