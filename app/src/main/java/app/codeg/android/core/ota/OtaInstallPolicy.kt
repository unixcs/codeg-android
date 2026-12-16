package app.codeg.android.core.ota

/**
 * 批v214 OTA 安装路由决策（纯函数，便于单测）。
 *
 * 优先级：
 *  1. 安装狮 + Shizuku 都在 → 静默安装（needconfirm=false，零点击，不依赖通知）。
 *  2. 否则若通知可用 → PackageInstaller session + 高优先级确认通知。
 *  3. 否则 → 系统安装器 intent（系统自己弹 UI，不需要我们的确认通知）。
 *
 * 关键：旧的 canInstall（未知来源授权）硬门槛被移除——静默路径不需要它；
 * session 提交若真的缺授权会抛 GRANT，UI 仍保留授权按钮兜底。
 */
object OtaInstallPolicy {

    fun select(
        installLionPresent: Boolean,
        shizukuPresent: Boolean,
        notificationsEnabled: Boolean,
    ): OtaInstallRoute = when {
        installLionPresent && shizukuPresent -> OtaInstallRoute.SILENT_THIRD_PARTY
        notificationsEnabled -> OtaInstallRoute.SESSION
        else -> OtaInstallRoute.SYSTEM
    }

    /**
     * 只有“版本号确实涨了”才认成功，且基线必须有效。用于 ACTION_MY_PACKAGE_REPLACED
     * 与监时的去重，避免重复通知。
     */
    fun shouldNotify(baselineVersionCode: Long, currentVersionCode: Long): Boolean =
        baselineVersionCode > 0 && currentVersionCode > baselineVersionCode
}

enum class OtaInstallRoute {
    /** 安装狮 Shizuku 零点击——无回调，靠 MY_PACKAGE_REPLACED / 超时收口。 */
    SILENT_THIRD_PARTY,
    /** PackageInstaller session——有状态回调，确认走高优先级通知。 */
    SESSION,
    /** 系统安装器 intent——系统弹 UI，无回调。 */
    SYSTEM,
}
