package com.phonepvr.friends.data.interactions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class InteractionImportFormatTest {

    @Test
    fun parsesTheDocumentedShapeAndIgnoresUnknownKeys() {
        val file = InteractionImportFormat.parse(
            """
            {
              "version": 1,
              "source": "Chat export",
              "producer": { "name": "my-script" },
              "interactions": [
                {
                  "externalId": "chat:1",
                  "match": { "phone": "+15550100001", "extra": true },
                  "occurredAt": 1767225600000,
                  "type": "MESSAGE",
                  "note": "Planned the weekend",
                  "countsAsContact": false
                },
                { "externalId": "chat:2", "match": { "displayName": "Asha" }, "occurredAt": 1, "type": "MEET" }
              ]
            }
            """.trimIndent(),
        )
        assertEquals("Chat export", file.source)
        assertEquals(2, file.interactions.size)
        val first = file.interactions[0].toIncoming()
        assertEquals("chat:1", first.externalId)
        assertEquals("+15550100001", first.phone)
        assertEquals(1_767_225_600_000L, first.occurredAt)
        assertEquals(false, first.countsAsContact)
        val second = file.interactions[1].toIncoming()
        assertEquals("Asha", second.displayName)
        assertNull(second.note)
        // countsAsContact defaults to true.
        assertEquals(true, second.countsAsContact)
    }

    @Test
    fun emptyListIsFine() {
        assertEquals(0, InteractionImportFormat.parse("""{"version":1}""").interactions.size)
    }

    @Test
    fun refusesNewerVersionsMalformedFilesAndOtherJson() {
        assertThrows(InvalidInteractionFileException::class.java) {
            InteractionImportFormat.parse("""{"version":2,"interactions":[]}""")
        }
        assertThrows(InvalidInteractionFileException::class.java) {
            InteractionImportFormat.parse("""{"version":0,"interactions":[]}""")
        }
        assertThrows(InvalidInteractionFileException::class.java) {
            InteractionImportFormat.parse("""{"version":1,"interactions":[""")
        }
        // A Bondwidth backup is JSON too, but not this format.
        assertThrows(InvalidInteractionFileException::class.java) {
            InteractionImportFormat.parse("""{"schemaVersion":3,"people":[]}""")
        }
        assertThrows(InvalidInteractionFileException::class.java) {
            InteractionImportFormat.parse("""{"version":1,"interactions":[{"occurredAt":"yesterday"}]}""")
        }
    }

    @Test
    fun refusesTooManyInteractions() {
        val one = """{"externalId":"x"}"""
        val text = """{"version":1,"interactions":[""" +
            List(InteractionImportFormat.MAX_INTERACTIONS + 1) { one }.joinToString(",") + "]}"
        assertThrows(InvalidInteractionFileException::class.java) { InteractionImportFormat.parse(text) }
    }
}
