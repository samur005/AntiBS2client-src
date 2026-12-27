package net.antibs.client.ui

import net.antibs.client.engine.ConnState
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerTapLogicTest {
    @Test fun rapidDuplicateIsSuppressedButAnotherServerIsNot() {
        assertEquals(true, ServerTapLogic.isDuplicateRequest("a" to 1000L, "a", 1150L))
        assertEquals(false, ServerTapLogic.isDuplicateRequest("a" to 1000L, "b", 1150L))
        assertEquals(false, ServerTapLogic.isDuplicateRequest("a" to 1000L, "a", 1350L))
        assertEquals(false, ServerTapLogic.isDuplicateRequest(null, "a", 1150L))
    }

    @Test fun idleAndErrorConnectEvenWhenAlreadySelected() {
        for (state in listOf(ConnState.DISCONNECTED, ConnState.ERROR)) {
            assertEquals(ServerTapLogic.Action.CONNECT, ServerTapLogic.action(state, false))
            assertEquals(ServerTapLogic.Action.CONNECT, ServerTapLogic.action(state, true))
        }
    }

    @Test fun activeSameHostDoesNotReconnectAndAnotherHostSwitches() {
        for (state in listOf(ConnState.CONNECTED, ConnState.CONNECTING)) {
            assertEquals(ServerTapLogic.Action.KEEP_CURRENT, ServerTapLogic.action(state, false))
            assertEquals(ServerTapLogic.Action.CONNECT, ServerTapLogic.action(state, true))
        }
    }

    @Test fun disconnectingDefersConnection() {
        assertEquals(ServerTapLogic.Action.WAIT_FOR_DISCONNECT, ServerTapLogic.action(ConnState.DISCONNECTING, false))
        assertEquals(ServerTapLogic.Action.WAIT_FOR_DISCONNECT, ServerTapLogic.action(ConnState.DISCONNECTING, true))
    }
}
