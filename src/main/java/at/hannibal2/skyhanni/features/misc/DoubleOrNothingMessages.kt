package at.hannibal2.skyhanni.features.misc

import at.hannibal2.skyhanni.api.event.HandleEvent
import at.hannibal2.skyhanni.data.ChatManager
import at.hannibal2.skyhanni.events.chat.SkyHanniChatEvent
import at.hannibal2.skyhanni.events.minecraft.SkyHanniTickEvent
import at.hannibal2.skyhanni.events.minecraft.WorldChangeEvent
import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.ChatUtils
import at.hannibal2.skyhanni.utils.ChatUtils.passedSinceSent
import at.hannibal2.skyhanni.utils.ItemUtils.repoItemName
import at.hannibal2.skyhanni.utils.NeuInternalName
import at.hannibal2.skyhanni.utils.NumberUtil.formatInt
import at.hannibal2.skyhanni.utils.RegexUtils.groupOrNull
import at.hannibal2.skyhanni.utils.RegexUtils.matchMatcher
import at.hannibal2.skyhanni.utils.RegexUtils.matches
import at.hannibal2.skyhanni.utils.SimpleTimeMark
import at.hannibal2.skyhanni.utils.StringUtils.removeColor
import at.hannibal2.skyhanni.utils.chat.TextHelper.asComponent
import at.hannibal2.skyhanni.utils.compat.formattedTextCompat
import at.hannibal2.skyhanni.utils.repopatterns.RepoPattern
import net.minecraft.client.multiplayer.chat.GuiMessage
import kotlin.time.Duration.Companion.seconds

class DoubleOrNothingRoll(val doubled: Boolean, val internalName: NeuInternalName?, val amount: Int, val name: String)

@SkyHanniModule
object DoubleOrNothingMessages {

    private val patternGroup = RepoPattern.group("misc.doubleornothing.messages")

    /**
     * REGEX-TEST: RARE DROP! (Golden Tooth) (+164 Magic Find)
     * REGEX-TEST: VERY RARE DROP! (4x Hamster Wheel) (+164 Magic Find)
     * REGEX-TEST: CRAZY RARE DROP! (Enchanted Book (Bobbin' Time V)) (+164 Magic Find)
     * REGEX-FAIL: Guild > [MVP+] Someone: RARE DROP! (Golden Tooth)
     */
    private val dropPattern by patternGroup.pattern(
        "drop",
        "^(?:[A-Z]+ )+DROP! \\((?:(?<amount>[\\d,]+)x )?(?<item>.+?)\\)(?: \\(.*\\))?$",
    )

    /**
     * WRAPPED-REGEX-TEST: "  VANGUARD CORPSE LOOT!"
     * WRAPPED-REGEX-TEST: "  GOLD CHEST REWARDS"
     * WRAPPED-REGEX-TEST: "  EMERALD CHEST REWARDS"
     * REGEX-FAIL: Guild > [MVP+] Someone: VANGUARD CORPSE LOOT!
     */
    private val summaryStartPattern by patternGroup.pattern("summary.start", "^ *(?:[A-Z]+ )+(?:CORPSE LOOT!|CHEST REWARDS)$")

    /**
     * REGEX-TEST: ▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬
     */
    private val summaryEndPattern by patternGroup.pattern("summary.end", "^▬{20,}$")

    /**
     * WRAPPED-REGEX-TEST: "    Glacite Powder x63,605"
     * WRAPPED-REGEX-FAIL: "    Tungsten Plate x2"
     */
    private val summaryPowderPattern by patternGroup.pattern("summary.powder", "^ {2,}Glacite Powder x[\\d,]+$")

    /**
     * WRAPPED-REGEX-TEST: "    Tungsten Plate x2"
     * WRAPPED-REGEX-TEST: "    Glacite Powder x63,605"
     * WRAPPED-REGEX-TEST: "    Enchanted Book (Ice Cold I)"
     * WRAPPED-REGEX-FAIL: "[Sacks] +2 items, -1 item. (Last 5s.)"
     */
    private val summaryItemPattern by patternGroup.pattern("summary.item", "^ {2,}(?<name>.+?)(?: x(?<amount>[\\d,]+))?$")

    private class Pending(val roll: DoubleOrNothingRoll, val hidden: Boolean)

    private val pending = mutableListOf<Pending>()
    private var lastRoll = SimpleTimeMark.farPast()
    private var inSummary = false

    // The edit runs next tick, so two rolls of one item must not pick the same message.
    private val claimedDrops = mutableListOf<GuiMessage>()

    fun onRolls(rolls: List<DoubleOrNothingRoll>, hidden: Boolean) {
        for (roll in rolls) {
            if (markDropMessage(roll)) continue
            pending.add(Pending(roll, hidden))
        }
        lastRoll = SimpleTimeMark.now()
    }

    // Oldest first, so two drops of one item get their rolls in order.
    private fun markDropMessage(roll: DoubleOrNothingRoll): Boolean {
        val target = ChatUtils.chatMessages.asSequence()
            .takeWhile { it.passedSinceSent() < 3.seconds }
            .lastOrNull { message -> claimedDrops.none { it === message } && isUnmarkedDrop(message, roll) } ?: return false
        claimedDrops.add(target)
        val tag = if (roll.doubled) " §a(Doubled)" else " §c(Deleted)"
        ChatManager.editMessage(
            replacement = {
                DoubleOrNothingDropText.rewrite(it.formattedTextCompat(), roll.doubled)?.asComponent() ?: it.copy().append(tag)
            },
            reason = "double or nothing",
        ) { it === target }
        return true
    }

    private fun isUnmarkedDrop(message: GuiMessage, roll: DoubleOrNothingRoll): Boolean {
        val text = message.content.formattedTextCompat().removeColor()
        if ("(Doubled)" in text || "(Deleted)" in text) return false
        return dropPattern.matchMatcher(text) {
            val amount = groupOrNull("amount")?.formatInt() ?: 1
            amount == roll.amount && group("item").normalized() == roll.name.normalized()
        } ?: false
    }

    // Modify runs after Allow, so the corpse tracker has already read the original line.
    @HandleEvent(onlyOnSkyblock = true)
    private fun onChat(event: SkyHanniChatEvent.Modify) {
        if (pending.isEmpty() && !inSummary) return
        val message = event.cleanMessage
        if (summaryStartPattern.matches(message)) {
            inSummary = true
            return
        }
        if (!inSummary || message.isBlank()) return
        // Corpse loot no longer lists deleted items. They go above the powder, which comes last, or else above the bar.
        if (summaryPowderPattern.matches(message)) {
            addMissingAbove(event)
            return
        }
        summaryItemPattern.matchMatcher(message) {
            val name = group("name").normalized()
            val shown = groupOrNull("amount")?.formatInt() ?: 1
            markSummaryLine(event, name, shown)
            return
        }
        inSummary = false
        if (summaryEndPattern.matches(message)) addMissingAbove(event)
    }

    private fun addMissingAbove(event: SkyHanniChatEvent.Modify) {
        val extra = results(onlyHidden = false).map { "    $it" }
        pending.clear()
        if (extra.isEmpty()) return
        val text = (extra + event.chatComponent.formattedTextCompat()).joinToString("\n")
        event.replaceComponent(text.asComponent(), "double_or_nothing")
    }

    private fun markSummaryLine(event: SkyHanniChatEvent.Modify, name: String, shown: Int) {
        val rolls = pending.filter { it.roll.name.normalized() == name }
        if (rolls.isEmpty()) return
        val gained = rolls.filter { it.roll.doubled }.sumOf { it.roll.amount }
        val lost = rolls.filterNot { it.roll.doubled }.sumOf { it.roll.amount }
        val (before, after) = DoubleOrNothingDropText.beforeAndAfter(shown, gained, lost)
        val formatted = event.chatComponent.formattedTextCompat()
        val text = DoubleOrNothingDropText.rewriteSummaryLine(formatted, before, after) ?: return
        event.replaceComponent(text.asComponent(), "double_or_nothing")
        pending.removeAll(rolls)
    }

    @HandleEvent
    private fun onTick(event: SkyHanniTickEvent) {
        claimedDrops.clear()
        if (pending.isEmpty() && !inSummary) return
        if (inSummary && lastRoll.passedSince() < 5.seconds) return
        if (lastRoll.passedSince() < 1.seconds) return
        flush()
    }

    @HandleEvent
    private fun onWorldChange(event: WorldChangeEvent) {
        flush()
    }

    // Only for hidden rolls: a visible roll line already says what happened.
    private fun flush() {
        val results = results(onlyHidden = true)
        pending.clear()
        inSummary = false
        if (results.isNotEmpty()) ChatUtils.chat("§eDouble or Nothing: " + results.joinToString("§7, "))
    }

    private fun results(onlyHidden: Boolean): List<String> =
        pending.groupBy { it.roll.name.normalized() }.values
            .filter { group -> !onlyHidden || group.any { it.hidden } }
            .map { group ->
                val first = group.first().roll
                val name = first.internalName?.repoItemName ?: "§f${first.name}"
                val before = group.sumOf { it.roll.amount }
                val after = group.filter { it.roll.doubled }.sumOf { it.roll.amount * 2 }
                DoubleOrNothingDropText.result(name, before, after)
            }

    private fun String.normalized() = DoubleOrNothingDropText.withoutSymbol(this)
}
