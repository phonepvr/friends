package com.phonepvr.friends.data.interactions

import com.phonepvr.friends.domain.interactions.InteractionImportSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class InteractionDropFilesTest {

    @Test
    fun onlyJsonFilesArePendingAndReadOnesAreRenamed() {
        assertEquals(true, InteractionDropFiles.isPending("2026-12-08.json"))
        assertEquals(true, InteractionDropFiles.isPending("EXPORT.JSON"))
        assertEquals(false, InteractionDropFiles.isPending("2026-12-08.json.imported"))
        assertEquals(false, InteractionDropFiles.isPending("Bondwidth-backup-20261208-101010.zip"))
        assertEquals("a.json.imported", InteractionDropFiles.doneName("a.json"))
    }

    @Test
    fun resultLine() {
        assertEquals("No new files", InteractionDropFiles.describe(0, 0, InteractionImportSummary.EMPTY))
        assertEquals(
            "12 added, 3 already there, 1 with no matching bond from 2 files; 1 file could not be read",
            InteractionDropFiles.describe(2, 1, InteractionImportSummary(12, 3, 1, 0, 4)),
        )
        assertEquals(
            "0 added, 2 invalid from 1 file",
            InteractionDropFiles.describe(1, 0, InteractionImportSummary(0, 0, 0, 2, 0)),
        )
    }
}
