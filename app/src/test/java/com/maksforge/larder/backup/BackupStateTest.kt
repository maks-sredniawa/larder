package com.maksforge.larder.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupStateTest {
    private val on = BackupSetup(on = true, serverId = "s", albums = setOf("camera"))
    private val some = Seen(LibraryAccess.Full, total = 10, left = 4)
    private val none = some.copy(left = 0)
    private val moving = BackupProgress(Photo("u", "a.jpg", 1, 1, 1))

    private fun state(
        setup: BackupSetup = on,
        progress: BackupProgress? = null,
        seen: Seen = some,
        network: NetworkKind = NetworkKind.Unmetered,
    ) = backupState(setup, progress, seen, network)

    private fun after(trouble: BackupTrouble) = on.copy(trouble = trouble)

    @Test
    fun `what the user has to fix comes before all that passes by itself`() {
        assertEquals(BackupState.Off, state(on.copy(on = false), seen = some.copy(access = LibraryAccess.None)))
        assertEquals(BackupState.NoAccess, state(seen = Seen(LibraryAccess.None, 0, 0), network = NetworkKind.None))
        assertEquals(BackupState.Partial, state(progress = moving, seen = some.copy(access = LibraryAccess.Selected)))
        assertEquals(BackupState.Revoked, state(after(BackupTrouble.Revoked), seen = none))
        assertEquals(BackupState.OtherKey, state(after(BackupTrouble.OtherKey), network = NetworkKind.Metered))
        assertEquals(BackupState.ServerFull, state(after(BackupTrouble.ServerFull), network = NetworkKind.Metered))
    }

    @Test
    fun `nothing left is done, also with a server out of reach, but a photo left out is not`() {
        assertEquals(BackupState.Done, state(seen = none, network = NetworkKind.None))
        assertEquals(BackupState.Done, state(after(BackupTrouble.LostServer), seen = none))
        assertEquals(BackupState.SomeLeftOut, state(on.copy(leftOut = 4)))
        assertEquals(BackupState.SomeLeftOut, state(on.copy(leftOut = 5)))
        assertEquals(BackupState.Running, state(on.copy(leftOut = 3)))
    }

    @Test
    fun `it says what it waits for`() {
        assertEquals(BackupState.NeedsWifi, state(network = NetworkKind.Metered))
        assertEquals(BackupState.NeedsWifi, state(after(BackupTrouble.LostServer), network = NetworkKind.None))
        assertEquals(BackupState.WaitsForServer, state(after(BackupTrouble.LostServer)))
        assertEquals(BackupState.WaitsForServer, state(on.copy(onMobileData = true), network = NetworkKind.None))
        assertEquals(BackupState.Refused, state(after(BackupTrouble.Refused)))
        assertEquals(BackupState.Paused, state(progress = BackupProgress(giveWay = true)))
        assertEquals(BackupState.Running, state(on.copy(onMobileData = true), network = NetworkKind.Metered))
        assertEquals(BackupState.Running, state(progress = moving))
    }

    @Test
    fun `without an album or a photo there is nothing to wait for`() {
        assertEquals(BackupState.NoAlbum, state(on.copy(albums = emptySet()), network = NetworkKind.Metered))
        assertEquals(BackupState.Empty, state(seen = Seen(LibraryAccess.Full, 0, 0)))
    }
}
