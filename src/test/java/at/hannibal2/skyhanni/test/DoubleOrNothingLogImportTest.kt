package at.hannibal2.skyhanni.test

import at.hannibal2.skyhanni.features.misc.doubleornothing.DoubleOrNothingLogImport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.io.path.createTempDirectory

class DoubleOrNothingLogImportTest {

    private val dir = createTempDirectory().toFile()

    private fun skyHanniLog() = File(dir, "all.log").apply {
        writeText(
            """
            12:00:01 [allowed] §aYou are playing on profile: §eApple§b (Co-op)
            12:00:05 [allowed] §a§lJACKPOT! §r§r§r§eYou just §r§a§lDOUBLED §r§r§r§ea §r§5Fuming Potato Book§r§e!
            12:00:06 [DOUBLE_OR_NOTHING_CHEAP] §c§lWOMP WOMP! §r§r§r§eYou just §r§c§lDELETED §r§r§r§ea §r§9Golden Tooth§r§e!
            12:00:07 [allowed] §9Guild > §b[MVP+] Someone§f: JACKPOT! You just DOUBLED a Golden Tooth!
            12:00:08 [allowed] §r§aYour profile was changed to: §eBanana
            12:00:09 [allowed] §a§lJACKPOT! §r§r§r§eYou just §r§a§lDOUBLED §r§r§r§ea §r§7[Lvl 1] §r§fHound§r§e!
            """.trimIndent(),
        )
    }

    private fun minecraftLog(name: String, lines: String) = File(dir, name).apply {
        GZIPOutputStream(outputStream()).bufferedWriter().use { it.write(lines.trimIndent()) }
    }

    @Test
    fun `skyhanni log keeps colors, hidden rolls and the profile`() {
        val rolls = DoubleOrNothingLogImport.readLog(skyHanniLog(), DoubleOrNothingLogImport.skyHanniFormat)
        // The guild line is read too, the tracker's own roll reading rejects it later.
        assertEquals(listOf("apple", "apple", "apple", "banana"), rolls.map { it.profile })
        assertEquals("JACKPOT! You just DOUBLED a Fuming Potato Book!", rolls[0].clean)
        assertTrue("§5Fuming Potato Book" in rolls[0].formatted)
        assertEquals(12 * 3600 + 6, rolls[1].second)
        assertEquals("JACKPOT! You just DOUBLED a [Lvl 1] Hound!", rolls[3].clean)
    }

    @Test
    fun `minecraft log of the same game is covered by the skyhanni log`() {
        val skyHanni = DoubleOrNothingLogImport.LogFile(
            dir,
            DoubleOrNothingLogImport.readLog(skyHanniLog(), DoubleOrNothingLogImport.skyHanniFormat),
        )
        val sameGame = minecraftLog(
            "2026-12-12-1.log.gz",
            """
            [12:00:01] [Render thread/INFO]: [System] [CHAT] You are playing on profile: Apple (Co-op)
            [12:00:06] [Render thread/INFO]: [System] [CHAT] JACKPOT! You just DOUBLED a Fuming Potato Book!
            [12:00:09] [Render thread/INFO]: [System] [CHAT] JACKPOT! You just DOUBLED a [Lvl 1] Hound!
            """,
        )
        val otherDay = minecraftLog(
            "2026-11-30-1.log.gz",
            """
            [18:20:00] [Render thread/INFO]: [System] [CHAT] You are playing on profile: Apple
            [18:21:00] [Render thread/INFO]: [System] [CHAT] WOMP WOMP! You just DELETED a Wolf Tooth x120!
            [18:21:30] [Render thread/INFO]: [System] [CHAT] JACKPOT! You just DOUBLED a Fuming Potato Book!
            """,
        )
        val same = DoubleOrNothingLogImport.readLog(sameGame, DoubleOrNothingLogImport.minecraftFormat)
        val other = DoubleOrNothingLogImport.readLog(otherDay, DoubleOrNothingLogImport.minecraftFormat)
        assertEquals(2, same.size)
        assertEquals(listOf("apple", "apple"), other.map { it.profile })
        assertTrue(DoubleOrNothingLogImport.covers(skyHanni, DoubleOrNothingLogImport.LogFile(sameGame, same)))
        assertFalse(DoubleOrNothingLogImport.covers(skyHanni, DoubleOrNothingLogImport.LogFile(otherDay, other)))
    }

    @Test
    fun `other log output does not become part of a chat message`() {
        val stackTrace = (1..50_000).map { "\tat some.mod.Class.method(Class.java:$it)" }
        val lines = listOf(
            "[10:00:00] [Render thread/INFO]: [System] [CHAT] You are playing on profile: Apple",
            "[10:00:01] [Render thread/INFO]: [System] [CHAT] JACKPOT! You just DOUBLED a Fuming Potato Book!",
            "[10:00:01] [Worker-Main-3/ERROR]: Something broke",
        ) + stackTrace + "[10:00:02] [Render thread/INFO]: [System] [CHAT] WOMP WOMP! You just DELETED a Wolf Tooth x120!"
        val log = minecraftLog("2026-12-01-1.log.gz", lines.joinToString("\n"))
        val rolls = DoubleOrNothingLogImport.readLog(log, DoubleOrNothingLogImport.minecraftFormat)
        assertEquals(
            listOf("JACKPOT! You just DOUBLED a Fuming Potato Book!", "WOMP WOMP! You just DELETED a Wolf Tooth x120!"),
            rolls.map { it.clean },
        )
    }
}
