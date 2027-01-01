package at.hannibal2.skyhanni.features.misc.doubleornothing

import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.ItemUtils
import at.hannibal2.skyhanni.utils.NumberUtil.addSeparators
import at.hannibal2.skyhanni.utils.NumberUtil.formatInt
import at.hannibal2.skyhanni.utils.RegexUtils.findAll
import at.hannibal2.skyhanni.utils.RegexUtils.findMatcher
import at.hannibal2.skyhanni.utils.RegexUtils.groupOrNull
import at.hannibal2.skyhanni.utils.RegexUtils.matchMatcher
import at.hannibal2.skyhanni.utils.RegexUtils.replace
import at.hannibal2.skyhanni.utils.repopatterns.RepoPattern
import java.util.regex.Matcher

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

    /**
     * REGEX-TEST: §9
     * REGEX-TEST: §r
     * REGEX-FAIL: §l
     */
    private val colorCodePattern by patternGroup.pattern("colorcode", "§[0-9a-fA-Fr]")

    /**
     * REGEX-TEST: §r§7[Lvl 1] §r§fHound§r§e!
     * REGEX-TEST: [Lvl 1] Hound!
     */
    private val petColorPattern by patternGroup.pattern("petcolor", "\\[Lvl \\d+] (?:§[lmnor])*(?:§(?<color>[0-9a-f]))?")

    /** The color of each pet name in [formatted], in order. It is the color of the pet's rarity. */
    fun petColors(formatted: String): List<Char?> = buildList {
        petColorPattern.findAll(formatted) { add(groupOrNull("color")?.first()) }
    }

    fun rewrite(formatted: String, doubled: Boolean): String? {
        fun Matcher.withResult() = formatted.replaceRange(start("item"), end("item"), resultText(group("item"), doubled))
        return itemPartPattern.findMatcher(formatted) { withResult() } ?: plainItemPartPattern.findMatcher(formatted) { withResult() }
    }

    private fun resultText(item: String, doubled: Boolean): String {
        fun build(head: String, amount: String, name: String) =
            if (doubled) "$head${amount}x → §a${(amount.formatInt() * 2).addSeparators()}x $name"
            else "$head${amount}x → §c0x " + name.withStrikethrough()

        return amountPattern.findMatcher(item) {
            build(item.substring(0, start()), group("amount"), item.substring(end()))
        } ?: build("§8", "1", item)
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

    // The roll says "Enchanted Book (Critical VI)", the drop message only "Critical VI". Pets can come without "Pet".
    fun comparableName(name: String) = withoutSymbol(ItemUtils.readBookTypeStrippedColor(name) ?: name).removeSuffix(" Pet")

    // A color code ends the strikethrough, so it is set again after each one. §r keeps it off the space after the name.
    private fun String.withStrikethrough() = "§m" + colorCodePattern.replace(this) { group() + "§m" } + "§r"
}
