package com.fairshare.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteCodesTest {
    @Test
    fun `typed code with or without the dash`() {
        assertEquals("K7MQ2XPA", InviteCodes.normalize("k7mq-2xpa"))
        assertEquals("K7MQ2XPA", InviteCodes.normalize(" K7MQ 2XPA "))
    }

    @Test
    fun `a whole shared message pasted in`() {
        // the group name has 8 letters too: only the dashed form counts in a longer text
        assertEquals("K7MQ2XPA", InviteCodes.normalize(InviteCodes.shareText("WAKACJE2", "K7MQ2XPA")))
    }

    @Test
    fun `not a code`() {
        assertNull(InviteCodes.normalize("K7MQ-2XP"))
        assertNull(InviteCodes.normalize("Dołącz do grupy"))
        // 0, O, 1, I and L are never used in codes
        assertNull(InviteCodes.normalize("K0MQ-2XPA"))
    }
}
