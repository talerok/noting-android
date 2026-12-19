package com.artem.noting

import com.artem.noting.data.sync.DropboxHttpException
import com.artem.noting.domain.MissingRemoteNotes
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncErrorTest {
    @Test fun distinguishesAccountNetworkAndFileFailures() {
        assertEquals(R.string.sync_auth, syncError(DropboxHttpException(400, true)).message)
        assertEquals(R.string.sync_auth, syncError(DropboxHttpException(401, false)).message)
        assertEquals(SyncStatus.Error(R.string.sync_http, 400), syncError(DropboxHttpException(400, false)))
        assertEquals(R.string.sync_network, syncError(UnknownHostException()).message)
        assertEquals(R.string.sync_format, syncError(IllegalArgumentException()).message)
        assertEquals(R.string.sync_missing, syncError(MissingRemoteNotes()).message)
        assertEquals(R.string.sync_conflict, syncError(DropboxHttpException(409, false)).message)
    }
}
