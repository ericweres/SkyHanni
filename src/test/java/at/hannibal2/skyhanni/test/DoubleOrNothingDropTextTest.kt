package at.hannibal2.skyhanni.test

import at.hannibal2.skyhanni.features.misc.doubleornothing.DoubleOrNothingDropText
import at.hannibal2.skyhanni.features.misc.doubleornothing.DoubleOrNothingMessages
import at.hannibal2.skyhanni.features.misc.doubleornothing.DoubleOrNothingRoll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DoubleOrNothingDropTextTest {

    private val single = "§9§lVERY RARE DROP! §r§7(§r§f§r§9Golden Tooth§r§7) §r§b(§r§b+164 Magic Find§r§b)"
    private val stack = "§9§lVERY RARE DROP! §r§7(§r§84x §r§9Hamster Wheel§r§7) §r§b(§r§b+164 Magic Find§r§b)"

    @Test
    fun `doubled stack shows old and new amount`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§r§84x → §a8x §r§9Hamster Wheel§r§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(stack, doubled = true),
        )
    }

    @Test
    fun `doubled single item shows 1x to 2x`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§81x → §a2x §r§f§r§9Golden Tooth§r§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(single, doubled = true),
        )
    }

    @Test
    fun `deleted single item goes to 0x and is crossed out`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§81x → §c0x §m§r§m§f§m§r§m§9§mGolden Tooth§r§m§r§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(single, doubled = false),
        )
    }

    @Test
    fun `deleted stack keeps its old amount`() {
        assertEquals(
            "§9§lVERY RARE DROP! §r§7(§r§84x → §c0x §m§r§m§9§mHamster Wheel§r§m§r§7) §r§b(§r§b+164 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite(stack, doubled = false),
        )
    }

    @Test
    fun `corpse reward line shows amount before and after`() {
        assertEquals(
            "    §r§9Suspicious Scrap §r§8x40 → §ax48",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§9Suspicious Scrap §r§8x48", before = 40, after = 48),
        )
    }

    @Test
    fun `corpse reward line without amount`() {
        assertEquals(
            "    §r§fEnchanted Book (Ice Cold I§r§f) §r§8x1 → §ax2",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§fEnchanted Book (Ice Cold I§r§f)", before = 1, after = 2),
        )
    }

    @Test
    fun `gemstone symbol stays in the name`() {
        assertEquals(
            "    §r§5⸕ Flawless Aquamarine Gemstone §r§8x1 → §ax2",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§5⸕ Flawless Aquamarine Gemstone §r§8x2", before = 1, after = 2),
        )
    }

    @Test
    fun `deleted result is crossed out with x0`() {
        assertEquals(
            "§m§5§m⸕ Flawless Citrine Gemstone§r §r§8x1 → §cx0",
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
        assertEquals(40 to 48, DoubleOrNothingDropText.beforeAndAfter(48, gained = 24, lost = 16, listsResult = true))
    }

    @Test
    fun `corpse single doubled item`() {
        assertEquals(1 to 2, DoubleOrNothingDropText.beforeAndAfter(2, gained = 1, lost = 0, listsResult = true))
    }

    // Gold and Emerald chest: the rewards list the chest before the rolls, deleted items stay in it.
    @Test
    fun `chest rewards show the contents before the rolls`() {
        assertEquals(1 to 2, DoubleOrNothingDropText.beforeAndAfter(1, gained = 1, lost = 0, listsResult = false))
        assertEquals(1 to 0, DoubleOrNothingDropText.beforeAndAfter(1, gained = 0, lost = 1, listsResult = false))
    }

    // Umber Key x4 left after 4 were deleted: the corpse had 8, not 4.
    @Test
    fun `corpse item that was partly deleted`() {
        assertEquals(8 to 4, DoubleOrNothingDropText.beforeAndAfter(4, gained = 0, lost = 4, listsResult = true))
    }

    private fun book(doubled: Boolean) = DoubleOrNothingRoll(doubled, null, 1, "Enchanted Book (Ice Cold I)")

    // Two doubled books are listed as two lines of x2, each line gets one roll.
    @Test
    fun `corpse lists each book on its own line`() {
        val rolls = listOf(book(true), book(true))
        val first = DoubleOrNothingDropText.rollsForLine(rolls, shown = 2, listsResult = true)
        assertEquals(1, first.size)
        assertEquals(1, DoubleOrNothingDropText.rollsForLine(rolls - first.toSet(), shown = 2, listsResult = true).size)
    }

    // Refined Umber x2: one doubled (1 to 2) and one deleted, Hypixel shows a single line.
    @Test
    fun `corpse merged line takes doubled and deleted rolls`() {
        val rolls = listOf(DoubleOrNothingRoll(true, null, 1, "Refined Umber"), DoubleOrNothingRoll(false, null, 1, "Refined Umber"))
        assertEquals(rolls, DoubleOrNothingDropText.rollsForLine(rolls, shown = 2, listsResult = true))
        assertEquals(2 to 2, DoubleOrNothingDropText.beforeAndAfter(2, gained = 1, lost = 1, listsResult = true))
    }

    // Glacite Amalgamation drops as 4x and 2x, Hypixel lists the sum.
    @Test
    fun `corpse merged stack of two drops`() {
        fun amalgamation(doubled: Boolean, amount: Int) = DoubleOrNothingRoll(doubled, null, amount, "Glacite Amalgamation")
        val bothDoubled = listOf(amalgamation(true, 4), amalgamation(true, 2))
        assertEquals(bothDoubled, DoubleOrNothingDropText.rollsForLine(bothDoubled, shown = 12, listsResult = true))
        assertEquals(6 to 12, DoubleOrNothingDropText.beforeAndAfter(12, gained = 6, lost = 0, listsResult = true))
        val oneDeleted = listOf(amalgamation(true, 4), amalgamation(false, 2))
        assertEquals(oneDeleted, DoubleOrNothingDropText.rollsForLine(oneDeleted, shown = 8, listsResult = true))
        assertEquals(6 to 8, DoubleOrNothingDropText.beforeAndAfter(8, gained = 4, lost = 2, listsResult = true))
    }

    @Test
    fun `corpse deleted stack joins the line that is left`() {
        val rolls = listOf(DoubleOrNothingRoll(false, null, 4, "Umber Key"))
        assertEquals(rolls, DoubleOrNothingDropText.rollsForLine(rolls, shown = 4, listsResult = true))
    }

    @Test
    fun `chest rewards give each book line one roll`() {
        val rolls = listOf(book(true), book(false))
        assertEquals(listOf(rolls[0]), DoubleOrNothingDropText.rollsForLine(rolls, shown = 1, listsResult = false))
    }

    // Pets drop as "[Lvl 1] Hound", only the name color tells the rarity.
    @Test
    fun `pet rarity color comes from the roll line`() {
        val roll = "§c§lWOMP WOMP! §r§r§r§eYou just §r§c§lDELETED §r§r§r§ea §r§7[Lvl 1] §r§fHound§r§e!"
        assertEquals(listOf('f'), DoubleOrNothingDropText.petColors(roll))
        // An earlier item with the pet's name in it must not count.
        assertEquals(listOf('f'), DoubleOrNothingDropText.petColors("§r§aHound Collar§r§e! $roll"))
        assertEquals(listOf('5', 'f'), DoubleOrNothingDropText.petColors("§r§7[Lvl 1] §r§5Hound§r§e! $roll"))
        assertEquals(listOf(null), DoubleOrNothingDropText.petColors("[Lvl 1] Hound!"))
    }

    @Test
    fun `pet drop messages match their roll`() {
        val roll = DoubleOrNothingRoll(true, null, 1, "Baby Yeti Pet")
        assertTrue(DoubleOrNothingMessages.isDropOf("PET DROP! Baby Yeti (+168 ✯ Magic Find)", roll))
        assertTrue(DoubleOrNothingMessages.isDropOf("PET DROP! EPIC Baby Yeti (+168 ✯ Magic Find)", roll))
        assertTrue(DoubleOrNothingMessages.isDropOf("PET DROP! Baby Yeti", roll))
        assertTrue(DoubleOrNothingMessages.isDropOf("RARE DROP! Baby Yeti Pet (+173 Magic Find)", roll))
        assertFalse(DoubleOrNothingMessages.isDropOf("PET DROP! Slug (+1300☘)", roll))
    }

    @Test
    fun `book drop messages match their roll`() {
        val roll = DoubleOrNothingRoll(false, null, 1, "Enchanted Book (Soul Eater I)")
        assertTrue(DoubleOrNothingMessages.isDropOf("RARE REWARD! Enchanted Book (Soul Eater I)", roll))
        assertTrue(DoubleOrNothingMessages.isDropOf("CRAZY RARE DROP! (Enchanted Book (Soul Eater I)) (+164 Magic Find)", roll))
        assertTrue(DoubleOrNothingMessages.isDropOf("CRAZY RARE DROP! (Soul Eater I) (+143 Magic Find)", roll))
        assertTrue(DoubleOrNothingMessages.isDropOf("RARE DROP! Enchanted Book (+208 ✯ Magic Find)", roll))
        assertFalse(DoubleOrNothingMessages.isDropOf("RARE DROP! Enchanted Book (Critical VI)", roll))
    }

    @Test
    fun `stacked drop message needs the same amount`() {
        val roll = DoubleOrNothingRoll(true, null, 4, "Hamster Wheel")
        assertTrue(DoubleOrNothingMessages.isDropOf("VERY RARE DROP! (4x Hamster Wheel) (+164 Magic Find)", roll))
        assertFalse(DoubleOrNothingMessages.isDropOf("VERY RARE DROP! (Hamster Wheel) (+164 Magic Find)", roll))
    }

    @Test
    fun `deleted pet drop is crossed out`() {
        assertEquals(
            "§6§lRARE DROP! §81x → §c0x §m§r§m§f§mHound Pet§r §r§b(§r§b+173 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite("§6§lRARE DROP! §r§fHound Pet §r§b(§r§b+173 Magic Find§r§b)", doubled = false),
        )
    }

    @Test
    fun `doubled dungeon reward without magic find`() {
        assertEquals(
            "§r§6§lRARE REWARD! §81x → §a2x §r§5Fuming Potato Book",
            DoubleOrNothingDropText.rewrite("§r§6§lRARE REWARD! §r§5Fuming Potato Book", doubled = true),
        )
    }

    @Test
    fun `book roll matches the drop message with only the enchant`() {
        assertEquals("Critical VI", DoubleOrNothingDropText.comparableName("Enchanted Book (Critical VI)"))
        assertEquals("Critical VI", DoubleOrNothingDropText.comparableName("Critical VI"))
        assertEquals("Flawless Aquamarine Gemstone", DoubleOrNothingDropText.comparableName("⸕ Flawless Aquamarine Gemstone"))
    }

    @Test
    fun `doubled book drop`() {
        assertEquals(
            "§d§lCRAZY RARE DROP! §r§7(§81x → §a2x §r§9Critical VI§r§7) §r§b(§r§b+143 Magic Find§r§b)",
            DoubleOrNothingDropText.rewrite("§d§lCRAZY RARE DROP! §r§7(§r§9Critical VI§r§7) §r§b(§r§b+143 Magic Find§r§b)", doubled = true),
        )
    }

    @Test
    fun `chest reward line keeps its own indent`() {
        assertEquals(
            "  §m§r§m§f§mEnchanted Book (§r§m§d§mSoul Eater I§r§m§f§m)§r §r§8x1 → §cx0",
            DoubleOrNothingDropText.rewriteSummaryLine("  §r§fEnchanted Book (§r§dSoul Eater I§r§f)", before = 1, after = 0),
        )
    }

    @Test
    fun `reward line with a trailing space`() {
        assertEquals(
            "    §r§9Blue Goblin Egg §r§8x4 → §ax8",
            DoubleOrNothingDropText.rewriteSummaryLine("    §r§9Blue Goblin Egg §r§8x4 ", 4, 8),
        )
    }

    @Test
    fun `leading symbol is dropped`() {
        assertEquals("Flawless Aquamarine Gemstone", DoubleOrNothingDropText.withoutSymbol("⸕ Flawless Aquamarine Gemstone"))
        assertEquals("Dwarven O's Metallic Minis", DoubleOrNothingDropText.withoutSymbol("Dwarven O's Metallic Minis"))
    }

    private val gemstone = "§6§lRARE DROP! §r§5☠ Fine Onyx Gemstone §r§b(+150 Magic Find)"

    @Test
    fun `gemstone drop without parentheses`() {
        assertEquals(
            "§6§lRARE DROP! §81x → §a2x §r§5☠ Fine Onyx Gemstone §r§b(+150 Magic Find)",
            DoubleOrNothingDropText.rewrite(gemstone, doubled = true),
        )
        assertEquals(
            "§6§lRARE DROP! §81x → §c0x §m§r§m§5§m☠ Fine Onyx Gemstone§r §r§b(+150 Magic Find)",
            DoubleOrNothingDropText.rewrite(gemstone, doubled = false),
        )
    }

    @Test
    fun `message without item part is left alone`() {
        assertNull(DoubleOrNothingDropText.rewrite("§6§lRARE DROP!", doubled = true))
    }
}
