package net.antibs.client.deploy

/**
 * Official installer artifacts used at runtime (downloaded, SHA-256 verified, never bundled).
 * Pins are public release facts.
 */
enum class DeployKind {
    WdttPanel, Qwdtt, WdttPlus;

    val title: String get() = when (this) {
        WdttPanel -> "WDTT Panel"
        Qwdtt -> "qWDTT"
        WdttPlus -> "WDTT Plus"
    }

    val subtitle: String get() = when (this) {
        WdttPanel -> "Панель и нода на вашем VPS"
        Qwdtt -> "Нода qWDTT на VPS (x86_64)"
        WdttPlus -> "Нода WDTT Plus (arm64-установщик)"
    }
}

data class DeployArtifact(
    val url: String,
    val sha256: String,
    val licenseNote: String = "",
    val unpinnedFollowUp: String = "",
)

object DeployCatalog {
    val qwdttApk = DeployArtifact(
        url = "https://github.com/SpaceNeuroX/proxy-turn-vk-android/releases/download/v1.4.5/qwdtt-1.4.5-universal.apk",
        sha256 = "794a91308aadd0d7739f289a93ec10704baba8d313b60100438f0268d3dd112e",
    )
    val wdttPlusApk = DeployArtifact(
        url = "https://github.com/Ivan4537/WDTT-Plus/releases/download/v20/WDTT-Plus-v20-arm64-v8a-release.apk",
        sha256 = "918cc7ab477247ebdaca030c13c0d689ca1a9f59152217f8edf0484a943da0e3",
    )
    val panelInstaller = DeployArtifact(
        url = "https://raw.githubusercontent.com/ttrroyy/wdtt-panel/main/install.sh",
        sha256 = "16fde524d765452d4315152641e95a6e16e1bbc36734e3b5872e82c6c85713a9",
        unpinnedFollowUp = "Проверяется контрольная сумма текущего bootstrap-скрипта. Сам установщик затем клонирует официальный репозиторий wdtt-panel (ветка main) на сервере.",
    )

    fun artifact(kind: DeployKind): DeployArtifact = when (kind) {
        DeployKind.WdttPanel -> panelInstaller
        DeployKind.Qwdtt -> qwdttApk
        DeployKind.WdttPlus -> wdttPlusApk
    }

    fun successMarkers(kind: DeployKind): List<String> = when (kind) {
        DeployKind.Qwdtt -> listOf("WDTT_DEPLOY_OK")
        DeployKind.WdttPlus -> listOf("WDTT_INSTALL_RESULT=success", "WDTT_DEPLOY_OK")
        DeployKind.WdttPanel -> listOf("WDTT_PANEL_OK", "install complete", "Установка завершена")
    }

    data class Ports(
        val peer: Int = 56000,
        val wg: Int = 56001,
        val local: Int = 56003,
        val extra: Int = 56002,
        val ssh: Int = 22,
        val web: Int = 8080,
    )
}
