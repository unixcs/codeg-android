package app.codeg.android.core.ota

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.PendingIntentCompat
import app.codeg.android.MainActivity
import app.codeg.android.R
import app.codeg.android.core.common.LocaleManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 批v208 OTA notifications on a dedicated DEFAULT channel (`app_updates`):
 * "update available" is informative (shade + sound, never heads-up), progress
 * is ongoing with a fixed id (updates in place), terminal results get fresh
 * ids — the MIUI 沉淀 (m-20261115-0002): a repeated same-id notification is an
 * update, not a new banner, so anything that should re-announce must
 * increment.
 */
@Singleton
class OtaNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val resultId = AtomicInteger(47_100)

    fun ensureChannel() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val localized = LocaleManager.wrapReadOnly(context)
        val channel = android.app.NotificationChannel(
            CHANNEL_APP_UPDATES,
            localized.getString(R.string.notif_channel_app_updates),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = localized.getString(R.string.notif_channel_app_updates_desc)
            enableVibration(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        runCatching { nm.createNotificationChannel(channel) }
    }

    private fun contentIntent(): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
        // 批v209: tapping the notification opens the app AND pops the update
        // dialog — one beat, no digging through Settings.
        intent.putExtra(EXTRA_OPEN_OTA, true)
        return PendingIntent.getActivity(
            context,
            47_999,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun builder(title: String, text: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(app.codeg.android.R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent())
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    /** "Update available" — fresh id every post so MIUI re-banners; the
     *  previous announcement is cancelled first so the shade doesn't pile up
     *  one row per release (批v208 审查 R2-P2). */
    private var lastAvailableId = 0

    fun postUpdateAvailable(version: String, notes: String) {
        ensureChannel()
        val localized = LocaleManager.wrapReadOnly(context)
        val title = localized.getString(R.string.ota_notif_available_title)
        val text = localized.getString(R.string.ota_notif_available_text, version)
        val builder = builder(title, text)
        if (notes.isNotBlank()) builder.setStyle(NotificationCompat.BigTextStyle().bigText(notes))
        runCatching {
            val id = resultId.incrementAndGet()
            if (lastAvailableId != 0) getSystemService().cancel(lastAvailableId)
            getSystemService().notify(id, builder.build())
            lastAvailableId = id
        }
    }

    /** Download progress — fixed id, ongoing, updates in place. */
    fun postProgress(version: String, written: Long, total: Long?) {
        ensureChannel()
        val localized = LocaleManager.wrapReadOnly(context)
        val text = if (total != null && total > 0) {
            localized.getString(R.string.ota_notif_progress_with_total, written / (1024 * 1024), total / (1024 * 1024))
        } else {
            localized.getString(R.string.ota_notif_progress, written / (1024 * 1024))
        }
        val notification = builder(
            localized.getString(R.string.ota_notif_progress_title, version),
            text,
        )
            .setOngoing(true)
            .setProgress(100, if (total != null && total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else 0, false)
            .setAutoCancel(false)
            .build()
        runCatching { getSystemService().notify(PROGRESS_ID, notification) }
    }

    fun clearProgress() {
        runCatching { getSystemService().cancel(PROGRESS_ID) }
    }

    fun postInstallResult(success: Boolean, detail: String?) {
        clearProgress()
        val localized = LocaleManager.wrapReadOnly(context)
        val title = localized.getString(
            if (success) R.string.ota_notif_installed_title else R.string.ota_notif_failed_title,
        )
        val text = detail ?: localized.getString(
            if (success) R.string.ota_notif_installed_text else R.string.ota_notif_failed_text,
        )
        runCatching {
            getSystemService().notify(resultId.incrementAndGet(), builder(title, text).build())
        }
    }

    private fun getSystemService(): NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        const val CHANNEL_APP_UPDATES = "app_updates"

        /** 批v214: 安装确认需要 heads-up，独立 HIGH channel（已建 channel 重要性不可改）。 */
        const val CHANNEL_INSTALL_CONFIRM = "ota_install_confirm"

        /** 批v209: launch-intent extra — recipient pops the update dialog. */
        const val EXTRA_OPEN_OTA = "app.codeg.ota.EXTRA_OPEN_OTA"
        /** Stable ongoing-progress id (47-family; notifiers use 31/37/41/42/43). */
        const val PROGRESS_ID = 47_001

        // ── 批v214: 静态通知入口（receiver 无法注入 Hilt） ─────────────
        // 静态计数器与实例 resultId 分离；通知 id 与 PendingIntent requestCode 也分开。
        private val staticResultId = AtomicInteger(48_100)
        private const val CONFIRM_PI_REQ = 48_901
        private var lastTerminalKey: String? = null

        private fun manager(context: Context): NotificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private fun ensureConfirmChannel(context: Context) {
            val localized = LocaleManager.wrapReadOnly(context)
            val channel = android.app.NotificationChannel(
                CHANNEL_INSTALL_CONFIRM,
                localized.getString(R.string.notif_channel_install_confirm),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = localized.getString(R.string.notif_channel_install_confirm_desc)
                enableVibration(true)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
            runCatching { manager(context).createNotificationChannel(channel) }
        }

        private fun staticBuilder(context: Context, title: String, text: String) =
            NotificationCompat.Builder(context, CHANNEL_INSTALL_CONFIRM)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        /**
         * PackageInstaller 的确认弹窗：后台 receiver 不能直接 startActivity，
         * 改为高优先级通知，由用户点击才拉起系统确认页（Android 12+ BAL 例外）。
         * confirm 为 null 时退化为失败通知。
         */
        fun postInstallConfirmation(context: Context, confirm: Intent?) {
            ensureConfirmChannel(context)
            val localized = LocaleManager.wrapReadOnly(context)
            if (confirm == null) {
                postInstallResultDirect(context, false, null)
                return
            }
            // 通知 PendingIntent 从非 Activity context 发出，必须保留 NEW_TASK。
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(
                context,
                CONFIRM_PI_REQ,
                confirm,
                PendingIntentCompat.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val title = localized.getString(R.string.ota_notif_confirm_title)
            val text = localized.getString(R.string.ota_notif_confirm_text)
            val notification = staticBuilder(context, title, text)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_PROMPT)
                .build()
            runCatching { manager(context).notify(staticResultId.incrementAndGet(), notification) }
        }

        /** 失败结果：receiver 直接发，唯一终端通知出口之一（去重）。 */
        fun postInstallResultDirect(context: Context, success: Boolean, detail: String?) {
            val key = "fail:${detail ?: ""}"
            if (lastTerminalKey == key) return
            lastTerminalKey = key
            ensureConfirmChannel(context)
            val localized = LocaleManager.wrapReadOnly(context)
            val title = localized.getString(R.string.ota_notif_failed_title)
            val text = detail ?: localized.getString(R.string.ota_notif_failed_text)
            runCatching {
                manager(context).notify(
                    staticResultId.incrementAndGet(),
                    staticBuilder(context, title, text).build(),
                )
            }
        }

        /** 安装成功（新进程收到 MY_PACKAGE_REPLACED）——唯一的成功通知源。 */
        fun postInstalledDirect(context: Context) {
            if (lastTerminalKey == "success") return
            lastTerminalKey = "success"
            ensureConfirmChannel(context)
            val localized = LocaleManager.wrapReadOnly(context)
            val title = localized.getString(R.string.ota_notif_installed_title)
            val text = localized.getString(R.string.ota_notif_installed_text)
            runCatching {
                manager(context).notify(
                    staticResultId.incrementAndGet(),
                    staticBuilder(context, title, text).build(),
                )
            }
            runCatching { manager(context).cancel(PROGRESS_ID) }
        }

        /** 超时未完成（静默/系统路由无回调）——发一条可见提示，禁止静默卡死。 */
        fun postInstallIncomplete(context: Context) {
            if (lastTerminalKey == "incomplete") return
            lastTerminalKey = "incomplete"
            ensureConfirmChannel(context)
            val localized = LocaleManager.wrapReadOnly(context)
            val title = localized.getString(R.string.ota_notif_failed_title)
            val text = localized.getString(R.string.ota_install_check_manually)
            runCatching {
                manager(context).notify(
                    staticResultId.incrementAndGet(),
                    staticBuilder(context, title, text).build(),
                )
            }
        }
    }
}
