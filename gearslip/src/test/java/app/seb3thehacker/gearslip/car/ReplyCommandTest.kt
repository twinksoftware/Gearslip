package app.seb3thehacker.gearslip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyCommandTest {

    @Test
    fun plainAnswers() {
        assertEquals(ReplyCommand.SEND, ReplyCommand.of("Send it"))
        assertEquals(ReplyCommand.SEND, ReplyCommand.of("yes"))
        assertEquals(ReplyCommand.SEND, ReplyCommand.of("yes please send it"))
        assertEquals(ReplyCommand.CHANGE, ReplyCommand.of("change it"))
        assertEquals(ReplyCommand.CANCEL, ReplyCommand.of("cancel"))
        assertEquals(ReplyCommand.CANCEL, ReplyCommand.of("no"))
    }

    @Test
    fun aNoNeverSends() {
        assertEquals(ReplyCommand.CANCEL, ReplyCommand.of("don't send it"))
        assertEquals(ReplyCommand.CHANGE, ReplyCommand.of("no, change it"))
        assertEquals(ReplyCommand.CHANGE, ReplyCommand.of("okay, try again"))
    }

    @Test
    fun otherTalkIsIgnored() {
        assertNull(ReplyCommand.of(""))
        assertNull(ReplyCommand.of("okay so the new Stray Kids album is out"))
        assertNull(ReplyCommand.of("did you send Felix the tickets for the show on Friday"))
    }
}
