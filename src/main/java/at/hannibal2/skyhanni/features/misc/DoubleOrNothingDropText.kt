package at.hannibal2.skyhanni.features.misc

import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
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
    private val itemPartPattern by patternGroup.pattern("itempart", "DROP!.*?§7\\((?<item>.+?)§7\\)")

    /**
     * WRAPPED-REGEX-TEST: "    §r§9Tungsten Plate §r§8x2"
     * WRAPPED-REGEX-TEST: "    §r§9Blue Goblin Egg §r§8x4 "
     * WRAPPED-REGEX-TEST: "    §r§fEnchanted Book (Ice Cold I§r§f)"
     */
    private val summaryLinePattern by patternGroup.pattern(
        "summaryline",
        "^(?<indent> {2,})(?<name>.+?)(?: ?(?:§.)*x[\\d,]+)?(?:§.| )*$",
    )

    // Not right after §, or the 8 of a §8 color code would become part of the amount.
    private val amount = Regex("(?<!§)(\\d[\\d,]*)x ")
    private val formatCode = Regex("§[0-9a-fA-Fr]")

    fun rewrite(formatted: String, doubled: Boolean): String? {
        val matcher = itemPartPattern.matcher(formatted)
        if (!matcher.find()) return null
        val text = matcher.group("item")
        val match = amount.find(text)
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

    fun rewriteSummaryLine(formatted: String, before: Int, after: Int): String? =
        summaryLinePattern.matchMatcher(formatted) { group("indent") + result(group("name"), before, after) }

    // Corpse loot lists the result, chest rewards list the chest before the rolls: use the reading that fits.
    fun beforeAndAfter(shown: Int, gained: Int, lost: Int): Pair<Int, Int> {
        val rolled = gained + lost
        val beforeIfResult = shown - gained + lost
        return when {
            beforeIfResult == rolled -> beforeIfResult to shown
            shown == rolled -> shown to shown + gained - lost
            beforeIfResult > 0 -> beforeIfResult to shown
            else -> shown to shown + gained - lost
        }
    }

    fun result(name: String, before: Int, after: Int): String {
        val styledName = name.withFormat(if (after > 0) "§l" else "§m")
        val newAmount = if (after > 0) "§a§lx${after.addSeparators()}" else "§c§lx0"
        return "$styledName §r§8x${before.addSeparators()} → $newAmount"
    }

    // Gemstones may start with a symbol ("☠ Fine Onyx Gemstone") on one side only.
    fun withoutSymbol(name: String) = name.trimStart { !it.isLetterOrDigit() }.trim()

    // A color code ends bold and strikethrough, so the format is set again after each one.
    private fun String.withFormat(code: String) = code + replace(formatCode) { it.value + code }
}
