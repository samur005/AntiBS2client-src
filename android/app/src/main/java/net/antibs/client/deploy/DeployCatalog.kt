package net.antibs.client.deploy

/**
 * Official installer artifacts used at runtime (downloaded, SHA-256 verified, never bundled).
 * Pins are public release facts.
 */
enum class DeployKind {
    WdttPanel;

    val title: String get() = when (this) {
        WdttPanel -> "WDTT Panel"
    }

    val subtitle: String get() = when (this) {
        WdttPanel -> "Панель и нода на вашем VPS"
    }

    companion object {
        /** Saved state or links from older versions may refer to removed deploy items. */
        fun parse(name: String?): DeployKind? = entries.firstOrNull { it.name == name }
    }
}

data class DeployArtifact(
    val url: String,
    val sha256: String,
    val licenseNote: String = "",
    val unpinnedFollowUp: String = "",
)

object DeployCatalog {
    val panelInstaller = DeployArtifact(
        url = "https://raw.githubusercontent.com/ttrroyy/wdtt-panel/main/install.sh",
        sha256 = "16fde524d765452d4315152641e95a6e16e1bbc36734e3b5872e82c6c85713a9",
        unpinnedFollowUp = "Проверяется контрольная сумма текущего bootstrap-скрипта. Сам установщик затем клонирует официальный репозиторий wdtt-panel (ветка main) на сервере.",
    )

    fun artifact(kind: DeployKind): DeployArtifact = when (kind) {
        DeployKind.WdttPanel -> panelInstaller
    }
}
