package at.hannibal2.skyhanni.features.misc.doubleornothing

import at.hannibal2.skyhanni.api.event.HandleEvent
import at.hannibal2.skyhanni.data.ChatManager
import at.hannibal2.skyhanni.events.chat.SkyHanniChatEvent
import at.hannibal2.skyhanni.events.minecraft.SkyHanniTickEvent
import at.hannibal2.skyhanni.events.minecraft.WorldChangeEvent
import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.ChatUtils
import at.hannibal2.skyhanni.utils.ChatUtils.passedSinceSent
import at.hannibal2.skyhanni.utils.ChatUtils.skyhanniCreated
import at.hannibal2.skyhanni.utils.DelayedRun
import at.hannibal2.skyhanni.utils.ItemUtils.repoItemName
import at.hannibal2.skyhanni.utils.NumberUtil.formatInt
import at.hannibal2.skyhanni.utils.RegexUtils.groupOrNull
import at.hannibal2.skyhanni.utils.RegexUtils.matchMatcher
import at.hannibal2.skyhanni.utils.RegexUtils.matches
import at.hannibal2.skyhanni.utils.SimpleTimeMark
import at.hannibal2.skyhanni.utils.StringUtils.removeColor
import at.hannibal2.skyhanni.utils.chat.TextHelper.asComponent
import at.hannibal2.skyhanni.utils.compat.MinecraftCompat
import at.hannibal2.skyhanni.utils.compat.formattedTextCompat
import at.hannibal2.skyhanni.utils.repopatterns.RepoPattern
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.client.multiplayer.chat.GuiMessageSource
import net.minecraft.client.multiplayer.chat.GuiMessageTag
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@SkyHanniModule
object DoubleOrNothingMessages {

    private val patternGroup = RepoPattern.group("misc.doubleornothing.messages")

    /**
     * REGEX-TEST: RARE DROP! (Golden Tooth) (+164 Magic Find)
     * REGEX-TEST: VERY RARE DROP! (4x Hamster Wheel) (+164 Magic Find)
     * REGEX-TEST: CRAZY RARE DROP! (Enchanted Book (Bobbin' Time V)) (+164 Magic Find)
     * REGEX-TEST: RARE DROP! ☠ Fine Onyx Gemstone (+150 Magic Find)
     * REGEX-TEST: RARE DROP! Hound Pet (+173 Magic Find)
     * REGEX-TEST: CRAZY RARE DROP! (Critical VI) (+143 Magic Find)
     * REGEX-TEST: RARE REWARD! Fuming Potato Book
     * REGEX-FAIL: Guild > [MVP+] Someone: RARE DROP! (Golden Tooth)
     */
    private val dropPattern by patternGroup.pattern(
        "drop",
        "^(?:[A-Z]+ )+(?<type>DROP|REWARD)! \\(?(?:(?<amount>[\\d,]+)x )?(?<item>.+?)\\)?(?: \\(\\+.*\\))?$",
    )

    /**
     * WRAPPED-REGEX-TEST: "  VANGUARD CORPSE LOOT! "
     * WRAPPED-REGEX-TEST: "  GOLD CHEST REWARDS"
     * WRAPPED-REGEX-TEST: "  EMERALD CHEST REWARDS"
     * REGEX-FAIL: Guild > [MVP+] Someone: VANGUARD CORPSE LOOT!
     */
    private val summaryStartPattern by patternGroup.pattern("summary.start", "^ *(?:[A-Z]+ )+(?<type>CORPSE LOOT!|CHEST REWARDS) *$")

    /**
     * REGEX-TEST: ▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬
     */
    private val summaryEndPattern by patternGroup.pattern("summary.end", "^▬{20,} *$")

    /**
     * WRAPPED-REGEX-TEST: "    Glacite Powder x63,605"
     * WRAPPED-REGEX-TEST: "    Glacite Powder x63,061 "
     * WRAPPED-REGEX-FAIL: "    Tungsten Plate x2"
     */
    private val summaryPowderPattern by patternGroup.pattern("summary.powder", "^ {2,}Glacite Powder x[\\d,]+ *$")

    /**
     * WRAPPED-REGEX-TEST: "    Tungsten Plate x2"
     * WRAPPED-REGEX-TEST: "    Blue Goblin Egg x4 "
     * WRAPPED-REGEX-TEST: "    Glacite Powder x63,605"
     * WRAPPED-REGEX-TEST: "    Enchanted Book (Ice Cold I)"
     * WRAPPED-REGEX-FAIL: "[Sacks] +2 items, -1 item. (Last 5s.)"
     */
    private val summaryItemPattern by patternGroup.pattern("summary.item", "^ {2,}(?<name>.+?)(?: x(?<amount>[\\d,]+))? *$")

    private val pending = mutableListOf<DoubleOrNothingRoll>()
    private var summaryStart = SimpleTimeMark.farPast()
    private var inSummary = false
    private var summaryListsResult = false

    // The edit runs next tick, so two rolls of one item must not pick the same message.
    private val claimedDrops = mutableListOf<GuiMessage>()

    // Hypixel sends a reward line twice. With one copy marked, the other would stay as a second line.
    private class MarkedReward(val text: String, val time: SimpleTimeMark) {
        var copyHidden = false
    }

    private val markedRewards = mutableListOf<MarkedReward>()

    fun onRolls(rolls: List<DoubleOrNothingRoll>) {
        for (roll in rolls) {
            if (markDropMessage(roll)) continue
            pending.add(roll)
        }
    }

    // Oldest first, so two drops of one item get their rolls in order.
    private fun markDropMessage(roll: DoubleOrNothingRoll): Boolean {
        val target = ChatUtils.chatMessages.asSequence()
            .takeWhile { it.passedSinceSent() < 3.seconds }
            .lastOrNull { message -> claimedDrops.none { it === message } && isUnmarkedDrop(message, roll) } ?: return false
        claimedDrops.add(target)
        markedReward(target.cleanText())?.let { hideEarlierCopy(it, target) }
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
        val text = message.cleanText()
        if ("(Doubled)" in text || "(Deleted)" in text) return false
        return isDropOf(text, roll)
    }

    private fun isDropOf(text: String, roll: DoubleOrNothingRoll): Boolean = dropPattern.matchMatcher(text) {
        val amount = groupOrNull("amount")?.formatInt() ?: 1
        amount == roll.amount && group("item").normalized() == roll.name.normalized()
    } ?: false

    // Some rewards, like Fuming Potato Books from dungeon chests, are announced after their roll.
    private fun markLaterDrop(event: SkyHanniChatEvent.Modify): Boolean {
        // Read before the replacement, cleanMessage follows the new component.
        val original = event.cleanMessage
        val roll = pending.firstOrNull { isDropOf(original, it) } ?: return false
        val text = DoubleOrNothingDropText.rewrite(event.chatComponent.formattedTextCompat(), roll.doubled) ?: return false
        event.replaceComponent(text.asComponent(), "double_or_nothing")
        pending.remove(roll)
        markedReward(original)
        return true
    }

    private fun markedReward(text: String): MarkedReward? {
        if (dropPattern.matchMatcher(text) { group("type") } != "REWARD") return null
        return MarkedReward(text, SimpleTimeMark.now()).also { markedRewards.add(it) }
    }

    // A copy that came before the roll is already in chat. Waits a moment, in case another roll claims it.
    private fun hideEarlierCopy(reward: MarkedReward, marked: GuiMessage) = DelayedRun.runDelayed(250.milliseconds) {
        if (reward.copyHidden) return@runDelayed
        ChatManager.deleteMessage("double_or_nothing_duplicate") { message ->
            (message !== marked && message.passedSinceSent() < 3.seconds && message.cleanText() == reward.text)
                .also { if (it) reward.copyHidden = true }
        }
    }

    @HandleEvent(onlyOnSkyblock = true)
    private fun onChatAllow(event: SkyHanniChatEvent.Allow) {
        val reward = markedRewards.firstOrNull { !it.copyHidden && it.text == event.cleanMessage } ?: return
        reward.copyHidden = true
        event.blockedReason = "double_or_nothing_duplicate"
    }

    // Modify runs after Allow, so the corpse tracker has already read the original line.
    @HandleEvent(onlyOnSkyblock = true)
    private fun onChat(event: SkyHanniChatEvent.Modify) {
        if (pending.isEmpty() && !inSummary) return
        val message = event.cleanMessage
        if (markLaterDrop(event)) return
        summaryStartPattern.matchMatcher(message) {
            inSummary = true
            summaryStart = SimpleTimeMark.now()
            summaryListsResult = group("type") == "CORPSE LOOT!"
            return
        }
        if (!inSummary || message.isBlank()) return
        // Corpse loot no longer lists deleted items. They go above the powder, which comes last, or else above the bar.
        if (summaryPowderPattern.matches(message)) {
            addMissingAbove()
            return
        }
        summaryItemPattern.matchMatcher(message) {
            val name = group("name").normalized()
            val shown = groupOrNull("amount")?.formatInt() ?: 1
            markSummaryLine(event, name, shown)
            return
        }
        inSummary = false
        if (summaryEndPattern.matches(message)) addMissingAbove()
    }

    // One message per line: the chat indents the lines of a message with line breaks. Added right away instead of
    // queued like ChatUtils.chat, so they end up above the line this event is about.
    private fun addMissingAbove() {
        for (line in results()) {
            val component = "    $line".asComponent()
            component.skyhanniCreated = true
            MinecraftCompat.hud.chat.addMessage(component, null, GuiMessageSource.SYSTEM_CLIENT, GuiMessageTag.system())
        }
        pending.clear()
    }

    private fun markSummaryLine(event: SkyHanniChatEvent.Modify, name: String, shown: Int) {
        val matching = pending.filter { it.name.normalized() == name }
        val rolls = DoubleOrNothingDropText.rollsForLine(matching, shown, summaryListsResult)
        if (rolls.isEmpty()) return
        val gained = rolls.filter { it.doubled }.sumOf { it.amount }
        val lost = rolls.filterNot { it.doubled }.sumOf { it.amount }
        val (before, after) = DoubleOrNothingDropText.beforeAndAfter(shown, gained, lost, summaryListsResult)
        val formatted = event.chatComponent.formattedTextCompat()
        val text = DoubleOrNothingDropText.rewriteSummaryLine(formatted, before, after) ?: return
        event.replaceComponent(text.asComponent(), "double_or_nothing")
        pending.removeAll(rolls)
    }

    @HandleEvent
    private fun onTick(event: SkyHanniTickEvent) {
        claimedDrops.clear()
        markedRewards.removeIf { it.time.passedSince() > 1.seconds }
        if (inSummary) {
            if (summaryStart.passedSince() > 5.seconds) reset()
            return
        }
        // The loot list comes right after its rolls. Older rolls had no list, so they must not end up in the next one.
        pending.removeIf { it.time.passedSince() > 500.milliseconds }
    }

    @HandleEvent
    private fun onWorldChange(event: WorldChangeEvent) {
        reset()
    }

    // Rolls without a drop message or loot list only show up in the tracker.
    private fun reset() {
        pending.clear()
        inSummary = false
    }

    private fun results(): List<String> =
        pending.groupBy { it.name.normalized() }.values
            .map { group ->
                val first = group.first()
                val name = first.internalName?.repoItemName ?: "§f${first.name}"
                val before = group.sumOf { it.amount }
                val after = group.filter { it.doubled }.sumOf { it.amount * 2 }
                DoubleOrNothingDropText.result(name, before, after)
            }

    private fun GuiMessage.cleanText() = content.formattedTextCompat().removeColor()

    private fun String.normalized() = DoubleOrNothingDropText.comparableName(this)
}
