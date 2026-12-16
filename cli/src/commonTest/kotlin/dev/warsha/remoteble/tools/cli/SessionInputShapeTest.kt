package dev.warsha.remoteble.tools.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class SessionInputShapeTest {
    private fun issue(line: String) = sessionInputShapeIssue(Json.parseToJsonElement(line).jsonObject)

    @Test
    fun eachMalformedLineNamesTheFieldAtFault() {
        assertEquals("arguments is required; send {} when the command takes none",
            issue("""{"schemaVersion":1,"id":"c","command":"session.close"}"""))
        assertEquals("arguments must be an object", issue("""{"schemaVersion":1,"id":"c","command":"read","arguments":[]}"""))
        assertEquals("command must be a string", issue("""{"schemaVersion":1,"id":"c","command":7,"arguments":{}}"""))
        assertEquals("command must be a string", issue("""{"schemaVersion":1,"id":"c","arguments":{}}"""))
        assertNull(issue("""{"schemaVersion":1,"id":"c","command":"session.close","arguments":{}}"""))
    }
}
