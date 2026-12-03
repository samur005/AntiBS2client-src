package net.antibs.client.deploy

/**
 * Official installer artifacts used at runtime (downloaded, SHA-256 verified, never bundled).
 * Pins are public release facts.
 */
enum class DeployKind {
    WdttPanel, Mrtt, Qwdtt, Csqtt, WdttPlus, FreeTurn;

    val title: String get() = when (this) {
        WdttPanel -> "WDTT Panel"
        Mrtt -> "MRTT"
        Qwdtt -> "qWDTT"
        Csqtt -> "CSQTT"
        WdttPlus -> "WDTT Plus"
        FreeTurn -> "FreeTurn"
    }

    val subtitle: String get() = when (this) {
        WdttPanel -> "Панель и нода на вашем VPS"
        Mrtt -> "Сервер MRTT на VPS"
        Qwdtt -> "Нода qWDTT на VPS (x86_64)"
        Csqtt -> "Сервер CSQTT на VPS"
        WdttPlus -> "Нода WDTT Plus (arm64-установщик)"
        FreeTurn -> "Установщик FreeTurn"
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
    val csqttApk = DeployArtifact(
        url = "https://github.com/ttrroyy/MRTT/releases/download/v2.5.0-legacy/CSQTT-universal.apk",
        sha256 = "bbc261eff2fce56b0ee774271416b0764b34ee16349e9e250ce3c8d45d660d0f",
        licenseNote = "Официальный APK CSQTT распространяется под PolyForm Noncommercial 1.0.0. Файл скачивается в момент деплоя и не входит в приложение.",
    )
    val wdttPlusApk = DeployArtifact(
        url = "https://github.com/Ivan4537/WDTT-Plus/releases/download/v20/WDTT-Plus-v20-arm64-v8a-release.apk",
        sha256 = "918cc7ab477247ebdaca030c13c0d689ca1a9f59152217f8edf0484a943da0e3",
    )
    val mrttServer = DeployArtifact(
        url = "https://github.com/ttrroyy/MRTT/releases/download/v1.0/mrtt-server-v1.0.tar.gz",
        sha256 = "96f652ef4bc087d362ed4787a9a7baab077a3792f2fb5e8c5850fc4b615d3b34",
    )
    const val FREETURN_VERSION = "v4.2.1"
    val freeTurnInstaller = DeployArtifact(
        url = "https://github.com/hackdiaz-dev/free-turn-proxy/releases/download/$FREETURN_VERSION/install.sh",
        sha256 = "e17725c29237d344c1607d1391c91d977521834508640dc158f9b21c06414916",
    )
    val panelInstaller = DeployArtifact(
        url = "https://raw.githubusercontent.com/ttrroyy/wdtt-panel/main/install.sh",
        sha256 = "16fde524d765452d4315152641e95a6e16e1bbc36734e3b5872e82c6c85713a9",
        unpinnedFollowUp = "Проверяется контрольная сумма текущего bootstrap-скрипта. Сам установщик затем клонирует официальный репозиторий wdtt-panel (ветка main) на сервере.",
    )

    fun artifact(kind: DeployKind): DeployArtifact = when (kind) {
        DeployKind.WdttPanel -> panelInstaller
        DeployKind.Mrtt -> mrttServer
        DeployKind.Qwdtt -> qwdttApk
        DeployKind.Csqtt -> csqttApk
        DeployKind.WdttPlus -> wdttPlusApk
        DeployKind.FreeTurn -> freeTurnInstaller
    }

    fun successMarkers(kind: DeployKind): List<String> = when (kind) {
        DeployKind.Qwdtt -> listOf("WDTT_DEPLOY_OK")
        DeployKind.Csqtt -> listOf("CSQTT_DEPLOY_OK")
        DeployKind.Mrtt -> listOf("MRTT_DEPLOY_OK")
        DeployKind.WdttPlus -> listOf("WDTT_INSTALL_RESULT=success", "WDTT_DEPLOY_OK")
        DeployKind.WdttPanel -> listOf("WDTT_PANEL_OK", "install complete", "Установка завершена")
        DeployKind.FreeTurn -> emptyList() // JSON {"result":"ok"} is parsed separately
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
