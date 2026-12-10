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

/** One JACKPOT or WOMP WOMP result. [name] is the item name as the roll message wrote it. */
class DoubleOrNothingRoll(val doubled: Boolean, val internalName: NeuInternalName?, val amount: Int, val name: String)

/**
 * Shows what Double or Nothing did once the roll lines are hidden, where the loot is already listed:
 * on the RARE DROP message, in the lines of a corpse loot or chest rewards summary, or else in one short chat line.
 * Nothing changes for rolls whose own line is still shown.
 */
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
     * WRAPPED-REGEX-TEST: "    Tungsten Plate x2"
     * WRAPPED-REGEX-TEST: "    Glacite Powder x63,605"
     * WRAPPED-REGEX-TEST: "    Enchanted Book (Ice Cold I)"
     * WRAPPED-REGEX-FAIL: "[Sacks] +2 items, -1 item. (Last 5s.)"
     */
    private val summaryItemPattern by patternGroup.pattern("summary.item", "^ {2,}(?<name>.+?)(?: x(?<amount>[\\d,]+))?$")

    private class Pending(val roll: DoubleOrNothingRoll, val hidden: Boolean)

    /** Rolls waiting for their loot summary, or for the short line if none comes. */
    private val pending = mutableListOf<Pending>()
    private var lastRoll = SimpleTimeMark.farPast()
    private var inSummary = false

    /** Drop messages picked this tick: the edit runs later, so two rolls of one item must not pick the same one. */
    private val claimedDrops = mutableListOf<GuiMessage>()

    /** Called by the tracker for every roll message. [hidden]: the roll line itself is not shown. */
    fun onRolls(rolls: List<DoubleOrNothingRoll>, hidden: Boolean) {
        for (roll in rolls) {
            if (hidden && markDropMessage(roll)) continue
            // Rolls that stay visible still count for a summary's numbers, but change nothing on their own.
            pending.add(Pending(roll, hidden))
        }
        lastRoll = SimpleTimeMark.now()
    }

    /**
     * Rewrites the RARE DROP message of exactly this item and amount from the last seconds, if there is one.
     * The oldest one first, so two drops of one item get their rolls in order.
     */
    private fun markDropMessage(roll: DoubleOrNothingRoll): Boolean {
        val target = ChatUtils.chatMessages.asSequence()
            .takeWhile { it.passedSinceSent() < 3.seconds }
            .lastOrNull { message -> claimedDrops.none { it === message } && isUnmarkedDrop(message, roll) } ?: return false
        claimedDrops.add(target)
        val tag = if (roll.doubled) " §a(Doubled)" else " §c(Deleted)"
        ChatManager.editMessage(
            replacement = {
                // Falls back to a plain tag if the message has an unexpected format.
                DoubleOrNothingDropText.rewrite(it.formattedTextCompat(), roll.doubled)?.asComponent() ?: it.copy().append(tag)
            },
            reason = "double or nothing",
        ) { it === target }
        return true
    }

    private fun isUnmarkedDrop(message: GuiMessage, roll: DoubleOrNothingRoll): Boolean {
        val text = message.content.formattedTextCompat().removeColor()
        if ("(Doubled)" in text || "(Deleted)" in text) return false
        // A rewritten message reads "(4x → 8x Item)", so its item no longer matches the roll's name.
        return dropPattern.matchMatcher(text) {
            val amount = groupOrNull("amount")?.formatInt() ?: 1
            amount == roll.amount && group("item").normalized() == roll.name.normalized()
        } ?: false
    }

    // Runs after the corpse tracker read the original line: Fabric sends ALLOW before MODIFY.
    @HandleEvent(onlyOnSkyblock = true)
    private fun onChat(event: SkyHanniChatEvent.Modify) {
        if (pending.isEmpty() && !inSummary) return
        val message = event.cleanMessage
        if (summaryStartPattern.matches(message)) {
            inSummary = true
            return
        }
        if (!inSummary || message.isBlank()) return
        summaryItemPattern.matchMatcher(message) {
            val name = group("name").normalized()
            val shown = groupOrNull("amount")?.formatInt() ?: 1
            markSummaryLine(event, name, shown)
            return
        }
        // The summary is over. Corpse loot ends with a bar: deleted items are no longer listed there, so they and any
        // roll whose line was not found go above it. Without a bar, what is left goes into the short line.
        inSummary = false
        if (!summaryEndPattern.matches(message)) return
        val extra = hiddenResults().map { "    $it" }
        pending.clear()
        if (extra.isEmpty()) return
        val text = (extra + event.chatComponent.formattedTextCompat()).joinToString("\n")
        event.replaceComponent(text.asComponent(), "double_or_nothing")
    }

    private fun markSummaryLine(event: SkyHanniChatEvent.Modify, name: String, shown: Int) {
        val rolls = pending.filter { it.roll.name.normalized() == name }
        if (rolls.isEmpty()) return
        if (rolls.any { it.hidden }) {
            val gained = rolls.filter { it.roll.doubled }.sumOf { it.roll.amount }
            val lost = rolls.filterNot { it.roll.doubled }.sumOf { it.roll.amount }
            val (before, after) = DoubleOrNothingDropText.beforeAndAfter(shown, gained, lost)
            val formatted = event.chatComponent.formattedTextCompat()
            // If the line can not be rewritten, its rolls stay pending and end up in the short line.
            val text = DoubleOrNothingDropText.rewriteSummaryLine(formatted, before, after) ?: return
            event.replaceComponent(text.asComponent(), "double_or_nothing")
        }
        pending.removeAll(rolls)
    }

    @HandleEvent
    private fun onTick(event: SkyHanniTickEvent) {
        claimedDrops.clear()
        if (pending.isEmpty() && !inSummary) return
        // A summary that never ends must not keep the rolls forever.
        if (inSummary && lastRoll.passedSince() < 5.seconds) return
        if (lastRoll.passedSince() < 1.seconds) return
        flush()
    }

    @HandleEvent
    private fun onWorldChange(event: WorldChangeEvent) {
        // Warping right after a chest must not lose the hidden rolls. The chat survives the world change.
        flush()
    }

    /** Sends the short line for the hidden rolls that were shown nowhere else. */
    private fun flush() {
        val results = hiddenResults()
        pending.clear()
        inSummary = false
        if (results.isNotEmpty()) ChatUtils.chat("§eDouble or Nothing: " + results.joinToString("§7, "))
    }

    /** One "Item x1 → x2" text per pending item with at least one hidden roll; its visible rolls still count. */
    private fun hiddenResults(): List<String> =
        pending.groupBy { it.roll.name.normalized() }.values.filter { group -> group.any { it.hidden } }.map { group ->
            val first = group.first().roll
            val name = first.internalName?.repoItemName ?: "§f${first.name}"
            val before = group.sumOf { it.roll.amount }
            val after = group.filter { it.roll.doubled }.sumOf { it.roll.amount * 2 }
            DoubleOrNothingDropText.result(name, before, after)
        }

    private fun String.normalized() = DoubleOrNothingDropText.withoutSymbol(this)
}
