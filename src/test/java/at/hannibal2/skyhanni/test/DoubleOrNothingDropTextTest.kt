package at.hannibal2.skyhanni.test

import at.hannibal2.skyhanni.features.misc.DoubleOrNothingDropText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DoubleOrNothingDropTextTest {

    private val single = "§9§lVERY RARE DROP! §r§7(§r§f§r§9Golden Tooth§r§7) §r§b(§r§b+164 Magic Find§r§b)"
    private val stack = "§9§lVERY RARE DROP! §r§7(§r§84x §r§9Hamster Wheel§r§7) §r§b(§r§b+164 Magic Find§r§b)"

    @Test
    fun `doubled stack shows old and new amount`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§r§84x → §a§l8x §l§r§l§9§lHamster Wheel§r§l§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(stack, doubled = true),
        )
    }

    @Test
    fun `doubled single item shows 1x to 2x`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§81x → §a§l2x §l§r§l§f§l§r§l§9§lGolden Tooth§r§l§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(single, doubled = true),
        )
    }

    @Test
    fun `deleted single item goes to 0x and is crossed out`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§81x → §c§l0x §m§r§m§f§m§r§m§9§mGolden Tooth§r§m§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(single, doubled = false),
        )
    }

    @Test
    fun `deleted stack keeps its old amount`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§r§84x → §c§l0x §m§r§m§9§mHamster Wheel§r§m§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(stack, doubled = false),
        )
    }

    @Test
    fun `corpse reward line shows amount before and after`() {
        assertEquals(
            "    §l§r§l§9§lSuspicious Scrap §r§8x40 → §a§lx48",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§9Suspicious Scrap §r§8x48", before = 40, after = 48),
        )
    }

    @Test
    fun `corpse reward line without amount`() {
        assertEquals(
            "    §l§r§l§f§lEnchanted Book (Ice Cold I§r§l§f§l) §r§8x1 → §a§lx2",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§fEnchanted Book (Ice Cold I§r§f)", before = 1, after = 2),
        )
    }

    @Test
    fun `gemstone symbol stays in the name`() {
        assertEquals(
            "    §l§r§l§5§l⸕ Flawless Aquamarine Gemstone §r§8x1 → §a§lx2",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§5⸕ Flawless Aquamarine Gemstone §r§8x2", before = 1, after = 2),
        )
    }

    @Test
    fun `deleted result is crossed out with x0`() {
        assertEquals(
            "§m§5§m⸕ Flawless Citrine Gemstone §r§8x1 → §c§lx0",
            DoubleOrNothingDropText.result("§5⸕ Flawless Citrine Gemstone", before = 1, after = 0),
        )
    }

    @Test
    fun `line that is no reward line is left alone`() {
        assertNull(DoubleOrNothingDropText.rewriteSummaryLine("§6[Sacks] §r§a+2 items§r§e.", before = 1, after = 2))
    }

    // Vanguard corpse: Suspicious Scrap -8 +16 -8 +8, the summary shows the result x48.
    @Test
    fun `corpse summary shows the result`() {
        assertEquals(40 to 48, DoubleOrNothingDropText.beforeAndAfter(48, gained = 24, lost = 16))
    }

    @Test
    fun `corpse single doubled item`() {
        assertEquals(1 to 2, DoubleOrNothingDropText.beforeAndAfter(2, gained = 1, lost = 0))
    }

    // Gold and Emerald chest: the rewards list the chest before the rolls, deleted items stay in it.
    @Test
    fun `chest rewards show the contents before the rolls`() {
        assertEquals(1 to 2, DoubleOrNothingDropText.beforeAndAfter(1, gained = 1, lost = 0))
        assertEquals(1 to 0, DoubleOrNothingDropText.beforeAndAfter(1, gained = 0, lost = 1))
    }

    @Test
    fun `equal doubled and deleted amounts read the same either way`() {
        assertEquals(16 to 16, DoubleOrNothingDropText.beforeAndAfter(16, gained = 8, lost = 8))
    }

    @Test
    fun `chest reward line keeps its own indent`() {
        assertEquals(
            "  §m§r§m§f§mEnchanted Book (§r§m§d§mSoul Eater I§r§m§f§m) §r§8x1 → §c§lx0",
            DoubleOrNothingDropText.rewriteSummaryLine("  §r§fEnchanted Book (§r§dSoul Eater I§r§f)", before = 1, after = 0),
        )
    }

    @Test
    fun `reward line with a trailing space`() {
        assertEquals(
            "    §l§r§l§9§lBlue Goblin Egg §r§8x4 → §a§lx8",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§9Blue Goblin Egg §r§8x4 ", 4, 8),
        )
    }

    @Test
    fun `leading symbol is dropped`() {
        assertEquals("Flawless Aquamarine Gemstone", DoubleOrNothingDropText.withoutSymbol("⸕ Flawless Aquamarine Gemstone"))
        assertEquals("Dwarven O's Metallic Minis", DoubleOrNothingDropText.withoutSymbol("Dwarven O's Metallic Minis"))
    }

    @Test
    fun `message without item part is left alone`() {
        assertNull(DoubleOrNothingDropText.rewrite("§6§lRARE DROP! Something", doubled = true))
    }
}
