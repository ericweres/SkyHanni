package at.hannibal2.skyhanni.features.misc

import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.NumberUtil.addSeparators
import at.hannibal2.skyhanni.utils.NumberUtil.formatInt
import at.hannibal2.skyhanni.utils.RegexUtils.matchMatcher
import at.hannibal2.skyhanni.utils.repopatterns.RepoPattern

/**
 * The chat texts that show what Double or Nothing did, once its own JACKPOT/WOMP WOMP line is hidden.
 * Doubled items get a bold amount and name, deleted ones a bold red 0 and a crossed out name, so that a copy as plain
 * text still reads "4x → 0x Item". Kept apart from the tracker so it can be tested without the mod running.
 */
@SkyHanniModule
object DoubleOrNothingDropText {

    private val patternGroup = RepoPattern.group("misc.doubleornothing.droptext")

    /**
     * The first gray parentheses after "DROP!".
     * REGEX-TEST: §9§lVERY RARE DROP! §r§7(§r§84x §r§9Hamster Wheel§r§7) §r§b(§r§b+164 Magic Find§r§b)
     * REGEX-TEST: §9§lVERY RARE DROP! §r§7(§r§f§r§9Golden Tooth§r§7) §r§b(§r§b+164 Magic Find§r§b)
     */
    private val itemPartPattern by patternGroup.pattern("itempart", "DROP!.*?§7\\((?<item>.+?)§7\\)")

    /**
     * A reward line of a corpse loot or chest rewards summary.
     * WRAPPED-REGEX-TEST: "    §r§9Tungsten Plate §r§8x2"
     * WRAPPED-REGEX-TEST: "    §r§fEnchanted Book (Ice Cold I§r§f)"
     */
    private val summaryLinePattern by patternGroup.pattern(
        "summaryline",
        "^(?<indent> {2,})(?<name>.+?)(?: ?(?:§.)*x[\\d,]+)?(?:§.)*$",
    )

    // Not right after §, or the 8 of a §8 color code would become part of the amount.
    private val amount = Regex("(?<!§)(\\d[\\d,]*)x ")
    private val formatCode = Regex("§[0-9a-fA-Fr]")

    /**
     * The RARE DROP message with "(4x Hamster Wheel)" turned into "(4x → 8x Hamster Wheel)" or "(4x → 0x Hamster Wheel)",
     * or null if the message has no item part to rewrite.
     */
    fun rewrite(formatted: String, doubled: Boolean): String? {
        val matcher = itemPartPattern.matcher(formatted)
        if (!matcher.find()) return null
        val text = matcher.group("item")
        val match = amount.find(text)
        // Without an amount Hypixel shows just the name, so the drop was one item.
        val head = match?.let { text.substring(0, it.range.first) } ?: "§8"
        val oldAmount = match?.groupValues?.get(1) ?: "1"
        val name = match?.let { text.substring(it.range.last + 1) } ?: text
        val newText = if (doubled) {
            "$head${oldAmount}x → §a§l${(oldAmount.formatInt() * 2).addSeparators()}x " + name.withFormat("§l")
        } else {
            "$head${oldAmount}x → §c§l0x " + name.withFormat("§m")
        }
        return formatted.replaceRange(matcher.start("item"), matcher.end("item"), newText)
    }

    /**
     * A loot summary reward line with the amount before and after the rolls, keeping the line's own layout:
     * "    Tungsten Plate x1 → x2". Null if [formatted] is no reward line.
     */
    fun rewriteSummaryLine(formatted: String, before: Int, after: Int): String? =
        summaryLinePattern.matchMatcher(formatted) { group("indent") + result(group("name"), before, after) }

    /**
     * The amount of one item before and after its rolls, from the amount a loot summary shows and the summed amounts
     * the rolls [gained] (doubled) and [lost] (deleted).
     * Corpse loot lists the result (a deleted item is gone), chest rewards list the chest before the rolls (a deleted
     * item is still there): the reading that fits the rolls is used. If both fit, the doubled and deleted amounts are
     * equal and both readings give the same numbers.
     */
    fun beforeAndAfter(shown: Int, gained: Int, lost: Int): Pair<Int, Int> {
        val rolled = gained + lost
        val beforeIfResult = shown - gained + lost
        return when {
            beforeIfResult == rolled -> beforeIfResult to shown
            shown == rolled -> shown to shown + gained - lost
            // Part of the stack did not roll: guess that the list shows the result, like corpse loot.
            beforeIfResult > 0 -> beforeIfResult to shown
            else -> shown to shown + gained - lost
        }
    }

    /** "Name x1 → x2" (name bold) or "Name x1 → x0" (name crossed out), for a summary line or the short chat line. */
    fun result(name: String, before: Int, after: Int): String {
        val styledName = name.withFormat(if (after > 0) "§l" else "§m")
        val newAmount = if (after > 0) "§a§lx${after.addSeparators()}" else "§c§lx0"
        return "$styledName §r§8x${before.addSeparators()} → $newAmount"
    }

    /** Drops a leading symbol ("☠ Fine Onyx Gemstone") that the roll message and the loot lines do not always both have. */
    fun withoutSymbol(name: String) = name.trimStart { !it.isLetterOrDigit() }.trim()

    /** Bold or strikethrough for all of [this]: a color code ends it, so it is set again after each one. */
    private fun String.withFormat(code: String) = code + replace(formatCode) { it.value + code }
}
