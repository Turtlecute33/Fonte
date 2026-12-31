package app.fonte.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.fonte.MainActivity
import app.fonte.R
import app.fonte.install.Installer

/**
 * Five quiet channels: available updates, install prompts, installed updates, downloads, a refused GitHub token.
 * Nothing is shown on a secure lock screen: each notification is secret. An app cannot set this on a channel (the
 * system overwrites that field), so [builder] sets it. Notifications stay on the phone: no watch or car gets the
 * names of the apps (review T-L20).
 */
class Notifier(private val context: Context) {
    private val nm = context.getSystemService(NotificationManager::class.java)

    /** False when the user turned the notifications of Fonte off, or did not allow them. */
    val enabled: Boolean get() = nm.areNotificationsEnabled()

    /** Creates the channels. Once per process start, off the main thread. */
    fun setUp() {
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(UPDATES, "Available updates", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(PROMPTS, "Install requests", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(INSTALLED, "Installed updates", NotificationManager.IMPORTANCE_MIN),
                NotificationChannel(DOWNLOADS, "Downloads", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(TOKEN, "GitHub token", NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    fun updatesAvailable(names: List<String>) {
        if (names.isEmpty()) return nm.cancel(TAG_UPDATES, 0)
        val title = if (names.size == 1) "Update for ${names[0]}" else "${names.size} updates"
        val text = names.joinToString(", ")
        // The big text shows a list of names that is longer than one line.
        post(TAG_UPDATES, 0, builder(UPDATES).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(openApp()))
    }

    /** After a change in the app: [updatesAvailable], but only while that notification shows. One that the user removed stays away. */
    fun refreshUpdates(names: List<String>) {
        if (nm.activeNotifications.any { it.tag == TAG_UPDATES }) updatesAvailable(names)
    }

    /** One notice while GitHub refuses the token; [refused] false removes it. */
    fun tokenRefused(refused: Boolean) {
        if (!refused) return nm.cancel(TAG_TOKEN, 0)
        post(
            TAG_TOKEN,
            0,
            builder(TOKEN).setContentTitle("GitHub refused the token")
                .setContentText("Checks go on without it, at 60 requests an hour. Replace it in Settings.")
                .setContentIntent(openApp()).setAutoCancel(true),
        )
    }

    /** The app cannot install without the user: a tap opens the system prompt for this session. */
    fun confirm(sessionId: Int, name: String, prompt: Intent) {
        val tap = PendingIntent.getActivity(
            context,
            sessionId,
            prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        post(TAG_PROMPT, sessionId, builder(PROMPTS).setContentTitle("Tap to install $name").setContentIntent(tap).setAutoCancel(true))
    }

    fun cancelConfirm(sessionId: Int) = nm.cancel(TAG_PROMPT, sessionId)

    /** A tap opens the page of [appId], with its release notes. */
    fun installed(appId: String, name: String, version: String?) {
        val text = if (version.isNullOrEmpty()) name else "$name $version"
        post(TAG_INSTALLED, name.hashCode(), builder(INSTALLED).setContentTitle("Updated").setContentText(text).setContentIntent(openPage(appId)).setAutoCancel(true))
    }

    /** The progress of an install that the user started, for [DownloadJob]. */
    fun download(name: String?, task: Installer.Task?): Notification {
        val d = task as? Installer.Task.Progress
        val percent = if (d != null && d.total > 0) (d.done * 100 / d.total).toInt().coerceIn(0, 100) else -1
        val text = when {
            task == Installer.Task.Installing -> "Installing"
            task is Installer.Task.Checking -> "Checking the ${task.repo} index"
            percent >= 0 -> "Downloading $percent%"
            else -> "Downloading"
        }
        return builder(DOWNLOADS).setContentTitle(name ?: "Download").setContentText(text)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .setCategory(Notification.CATEGORY_PROGRESS).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp())
            .build()
    }

    private fun builder(channel: String) = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notification)
        .setVisibility(Notification.VISIBILITY_SECRET)
        .setLocalOnly(true)

    /**
     * The launcher intent: it brings the task to the front as it is. No "clear top": a system install prompt that is
     * open above the activity would close with no result.
     */
    private fun openApp() = PendingIntent.getActivity(
        context,
        0,
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** Through the alias [OPEN_APP]. The identifier gives each app its own PendingIntent, so the extras stay apart. */
    private fun openPage(appId: String) = PendingIntent.getActivity(
        context,
        0,
        Intent().setClassName(context, OPEN_APP).setIdentifier(appId).putExtra(EXTRA_APP, appId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun post(tag: String, id: Int, builder: Notification.Builder) {
        if (enabled) nm.notify(tag, id, builder.build())
    }

    companion object {
        /**
         * The non-exported alias of MainActivity for a tap on [installed]. Only Fonte can start it, so MainActivity
         * reads [EXTRA_APP] only from it. The name comes from the namespace: debug builds use the same name.
         */
        const val OPEN_APP = "app.fonte.OpenApp"
        const val EXTRA_APP = "app.fonte.app"
        private const val UPDATES = "updates"
        private const val PROMPTS = "prompts"
        private const val INSTALLED = "installed"
        private const val DOWNLOADS = "downloads"
        private const val TOKEN = "token"
        private const val TAG_UPDATES = "updates"
        private const val TAG_PROMPT = "prompt"
        private const val TAG_INSTALLED = "installed"
        private const val TAG_TOKEN = "token"
    }
}
