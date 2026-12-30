package net.antibs.client.deploy

data class DeployRequest(
    val kind: DeployKind,
    val auth: SshAuth,
    val sudoPassword: String? = null,
    val panelMode: String = "combined", // panel | node | combined
    val trustFingerprint: String? = null,
)

data class DeployResult(
    val ok: Boolean,
    val log: String,
    val link: String = "",
    val message: String = "",
)
