package net.antibs.client.deploy

data class DeployRequest(
    val kind: DeployKind,
    val auth: SshAuth,
    val sudoPassword: String? = null,
    val ports: DeployCatalog.Ports = DeployCatalog.Ports(),
    val dns: String = "1.1.1.1,1.0.0.1",
    val adminId: String = "",
    val panelMode: String = "combined", // panel | node | combined
    val ftMethod: String = "docker",
    val ftBackend: String = "new",
    val ftConnect: String = "",
    val ftMode: String = "udp",
    val ftObf: String = "rtpopus3",
    val mrttDocker: Boolean = true,
    val trustFingerprint: String? = null,
)

data class DeployResult(
    val ok: Boolean,
    val log: String,
    val link: String = "",
    val message: String = "",
)
