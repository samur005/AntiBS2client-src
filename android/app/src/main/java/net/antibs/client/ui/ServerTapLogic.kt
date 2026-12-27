package net.antibs.client.ui

import net.antibs.client.engine.ConnState

/** A server tap can only connect/select; unlike the power button it must never disconnect. */
internal object ServerTapLogic {
    enum class Action { CONNECT, KEEP_CURRENT, WAIT_FOR_DISCONNECT }

    /** A foreground-service launch updates VpnState asynchronously; ignore a rapid duplicate
     * request for the same host, but never block the user from switching to a different one. */
    fun isDuplicateRequest(last: Pair<String, Long>?, id: String, nowMs: Long): Boolean =
        last != null && last.first == id && nowMs - last.second in 0L..349L

    fun action(state: ConnState, selectionChanged: Boolean): Action = when (state) {
        ConnState.DISCONNECTED, ConnState.ERROR -> Action.CONNECT
        ConnState.CONNECTED, ConnState.CONNECTING ->
            if (selectionChanged) Action.CONNECT else Action.KEEP_CURRENT
        ConnState.DISCONNECTING -> Action.WAIT_FOR_DISCONNECT
    }
}
