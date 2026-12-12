package at.hannibal2.skyhanni.features.misc.doubleornothing

import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.ItemUtils
import at.hannibal2.skyhanni.utils.NumberUtil.addSeparators
import at.hannibal2.skyhanni.utils.NumberUtil.formatInt
import at.hannibal2.skyhanni.utils.RegexUtils.matchMatcher
import at.hannibal2.skyhanni.utils.repopatterns.RepoPattern

@SkyHanniModule
object DoubleOrNothingDropText {

    private val patternGroup = RepoPattern.group("misc.doubleornothing.droptext")

    /**
     * REGEX-TEST: §9§lVERY RARE DROP! §r§7(§r§84x §r§9Hamster Wheel§r§7) §r§b(§r§b+164 Magic Find§r§b)
     * REGEX-TEST: §9§lVERY RARE DROP! §r§7(§r§f§r§9Golden Tooth§r§7) §r§b(§r§b+164 Magic Find§r§b)
     */
    private val itemPartPattern by patternGroup.pattern("itempart", "(?:DROP|REWARD)!.*?§7\\((?<item>.+?)§7\\)")

    /**
     * Gemstones have no parentheses around the item.
     * REGEX-TEST: §6§lRARE DROP! §r§5☠ Fine Onyx Gemstone §r§b(+150 Magic Find)
     * REGEX-TEST: §6§lRARE DROP! §r§fHound Pet §r§b(§r§b+173 Magic Find§r§b)
     * REGEX-TEST: §r§6§lRARE REWARD! §r§5Fuming Potato Book
     */
    private val plainItemPartPattern by patternGroup.pattern(
        "itempart.plain",
        "(?:DROP|REWARD)! (?<item>(?:§.)*[^(§].*?)(?: ?(?:§.)*\\((?:§.)*\\+.*)?$",
    )

    /**
     * WRAPPED-REGEX-TEST: "    §r§9Tungsten Plate §r§8x2"
     * WRAPPED-REGEX-TEST: "    §r§9Blue Goblin Egg §r§8x4 "
     * WRAPPED-REGEX-TEST: "    §r§fEnchanted Book (Ice Cold I§r§f)"
     */
    private val summaryLinePattern by patternGroup.pattern(
        "summaryline",
        "^(?<indent> {2,})(?<name>.+?)(?: ?(?:§.)*x[\\d,]+)?(?:§.| )*$",
    )

    /**
     * Not right after §, or the 8 of a §8 color code would become part of the amount.
     * REGEX-TEST: §r§84x §r§9Hamster Wheel
     * REGEX-TEST: §r§81,234x §r§aEnchanted Gold
     * REGEX-FAIL: §r§9Golden Tooth
     */
    private val amountPattern by patternGroup.pattern("amount", "(?<!§)(?<amount>\\d[\\d,]*)x ")
    private val formatCode = Regex("§[0-9a-fA-Fr]")

    /** The last color code before [name], e.g. the rarity color of a pet name. */
    fun colorBefore(formatted: String, name: String): Char? =
        formatted.substringBefore(name, missingDelimiterValue = "")
            .windowed(2).lastOrNull { it[0] == '§' && it[1] in "0123456789abcdef" }?.get(1)

    fun rewrite(formatted: String, doubled: Boolean): String? {
        val matcher = itemPartPattern.matcher(formatted).takeIf { it.find() }
            ?: plainItemPartPattern.matcher(formatted).takeIf { it.find() }
            ?: return null
        val text = matcher.group("item")
        val match = amountPattern.matcher(text).takeIf { it.find() }
        val head = match?.let { text.substring(0, it.start()) } ?: "§8"
        val oldAmount = match?.group("amount") ?: "1"
        val name = match?.let { text.substring(it.end()) } ?: text
        val newText = if (doubled) {
            "$head${oldAmount}x → §a${(oldAmount.formatInt() * 2).addSeparators()}x $name"
        } else {
            "$head${oldAmount}x → §c0x " + name.withStrikethrough()
        }
        return formatted.replaceRange(matcher.start("item"), matcher.end("item"), newText)
    }

    fun rewriteSummaryLine(formatted: String, before: Int, after: Int): String? =
        summaryLinePattern.matchMatcher(formatted) { group("indent") + result(group("name"), before, after) }

    // Corpse loot lists what is left after the rolls, chest rewards list the chest before them.
    // Hypixel merges stackable drops into one line, but unstackable items like books get one line each.
    // So a line only takes the doubled rolls that fit its amount. Deleted rolls join the item's first line.
    fun rollsForLine(rolls: List<DoubleOrNothingRoll>, shown: Int, listsResult: Boolean): List<DoubleOrNothingRoll> {
        var listed = 0
        return rolls.filter { roll ->
            val part = when {
                !listsResult -> roll.amount
                roll.doubled -> roll.amount * 2
                else -> 0
            }
            (listed + part <= shown).also { if (it) listed += part }
        }
    }

    fun beforeAndAfter(shown: Int, gained: Int, lost: Int, listsResult: Boolean): Pair<Int, Int> =
        if (listsResult) shown - gained + lost to shown else shown to shown + gained - lost

    fun result(name: String, before: Int, after: Int): String {
        val styledName = if (after > 0) name else name.withStrikethrough()
        val newAmount = if (after > 0) "§ax${after.addSeparators()}" else "§cx0"
        return "$styledName §r§8x${before.addSeparators()} → $newAmount"
    }

    // Gemstones may start with a symbol ("☠ Fine Onyx Gemstone") on one side only.
    fun withoutSymbol(name: String) = name.trimStart { !it.isLetterOrDigit() }.trim()

    // The roll says "Enchanted Book (Critical VI)", the drop message only "Critical VI".
    fun comparableName(name: String) = withoutSymbol(ItemUtils.readBookTypeStrippedColor(name) ?: name)

    // A color code ends the strikethrough, so it is set again after each one. §r keeps it off the space after the name.
    private fun String.withStrikethrough() = "§m" + replace(formatCode) { it.value + "§m" } + "§r"
}
