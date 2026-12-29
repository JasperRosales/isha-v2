package dev.jasper.ishav2.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import dev.jasper.ishav2.IshaApp

/** Hears back from Android's installer, and from Android once isha was replaced. */
class UpdateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as IshaApp).container.updater
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> updater.onUpdated()
            ACTION_RESULT -> {
                val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                updater.onInstallResult(
                    intent.getStringExtra(EXTRA_VERSION).orEmpty(),
                    code,
                    intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                )
            }
        }
    }

    companion object {
        private const val ACTION_RESULT = "dev.jasper.ishav2.action.UPDATE_RESULT"
        private const val EXTRA_VERSION = "version"

        fun resultIntent(context: Context, sessionId: Int, version: String): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                sessionId,
                Intent(context, UpdateReceiver::class.java)
                    .setAction(ACTION_RESULT)
                    .putExtra(EXTRA_VERSION, version),
                // Mutable: Android adds the result to this intent.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
    }
}
