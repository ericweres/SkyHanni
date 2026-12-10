package at.hannibal2.skyhanni.features.misc

import at.hannibal2.skyhanni.SkyHanniMod
import at.hannibal2.skyhanni.api.event.HandleEvent
import at.hannibal2.skyhanni.config.commands.CommandCategory
import at.hannibal2.skyhanni.config.commands.CommandRegistrationEvent
import at.hannibal2.skyhanni.config.features.misc.DoubleOrNothingTrackerConfig.ListMode
import at.hannibal2.skyhanni.data.ItemAddManager
import at.hannibal2.skyhanni.data.ProfileStorageData
import at.hannibal2.skyhanni.data.bazaar.HypixelBazaarFetcher
import at.hannibal2.skyhanni.data.title.TitleManager
import at.hannibal2.skyhanni.events.ConfigLoadEvent
import at.hannibal2.skyhanni.events.ItemAddEvent
import at.hannibal2.skyhanni.events.chat.SkyHanniChatEvent
import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.ChatUtils
import at.hannibal2.skyhanni.utils.ConditionalUtils
import at.hannibal2.skyhanni.utils.InventoryUtils
import at.hannibal2.skyhanni.utils.ItemPriceUtils.formatCoin
import at.hannibal2.skyhanni.utils.ItemUtils.getInternalName
import at.hannibal2.skyhanni.utils.ItemUtils.repoItemName
import at.hannibal2.skyhanni.utils.NeuInternalName
import at.hannibal2.skyhanni.utils.NeuInternalName.Companion.toInternalName
import at.hannibal2.skyhanni.utils.NumberUtil.addSeparators
import at.hannibal2.skyhanni.utils.NumberUtil.formatInt
import at.hannibal2.skyhanni.utils.NumberUtil.formatPercentage
import at.hannibal2.skyhanni.utils.NumberUtil.shortFormat
import at.hannibal2.skyhanni.utils.RegexUtils.groupOrNull
import at.hannibal2.skyhanni.utils.SimpleTimeMark
import at.hannibal2.skyhanni.utils.SkyBlockUtils
import at.hannibal2.skyhanni.utils.StringUtils
import at.hannibal2.skyhanni.utils.collection.RenderableCollectionUtils.addSearchString
import at.hannibal2.skyhanni.utils.renderables.Renderable
import at.hannibal2.skyhanni.utils.renderables.RenderableUtils.addButton
import at.hannibal2.skyhanni.utils.renderables.Searchable
import at.hannibal2.skyhanni.utils.renderables.toSearchable
import at.hannibal2.skyhanni.utils.repopatterns.RepoPattern
import at.hannibal2.skyhanni.utils.tracker.ItemTrackerData
import at.hannibal2.skyhanni.utils.tracker.SessionUptime
import at.hannibal2.skyhanni.utils.tracker.SkyHanniItemTracker
import com.google.gson.annotations.Expose
import kotlin.math.abs

/**
 * Tracks the High Class Archfiend Helmet's "Double or Nothing" ability: every drop from dungeon chests, dyes,
 * experiments, frozen corpses, Kuudra chests and mobs gets doubled or deleted, and Hypixel says which in chat.
 */
@SkyHanniModule
object DoubleOrNothingTracker {

    private val config get() = SkyHanniMod.feature.misc.doubleOrNothingTracker
    private val patternGroup = RepoPattern.group("misc.doubleornothing")

    // Matched against the message without color codes. Raw form, for reference:
    // §a§lJACKPOT! §r§r§r§eYou just §r§a§lDOUBLED §r§r§r§ea §r§aEnchanted Fig Log§r§e!
    // §c§lWOMP WOMP! §r§r§r§eYou just §r§c§lDELETED §r§r§r§ea §r§aWolf Tooth §r§8x117§r§e!

    /**
     * REGEX-TEST: JACKPOT! You just DOUBLED a Enchanted Dark Oak Log!
     * REGEX-TEST: JACKPOT! You just DOUBLED a Wolf Tooth x186!
     * REGEX-TEST: JACKPOT! You just DOUBLED a Wolf Tooth x192!
     * REGEX-TEST: JACKPOT! You just DOUBLED a Enchanted Fig Log!
     * REGEX-TEST: JACKPOT! You just DOUBLED an Necron's Handle!
     * REGEX-TEST: JACKPOT! You just DOUBLED a Enchanted Gold x1,234!
     * REGEX-TEST: WOMP WOMP! You just DELETED a Enchanted Acacia Log!
     * REGEX-TEST: WOMP WOMP! You just DELETED a Wolf Tooth x120!
     * REGEX-TEST: WOMP WOMP! You just DELETED a Wolf Tooth x117!
     */
    private val rollPattern by patternGroup.pattern(
        "roll",
        "(?:JACKPOT|WOMP WOMP)! You just (?<result>DOUBLED|DELETED) an? (?<item>.+?)(?: x(?<amount>[\\d,]+))?!",
    )

    private val HELMET = "HIGH_CLASS_ARCHFIEND_HELMET".toInternalName()

    /** Each list scrolls on its own; the doubled list uses the tracker's default scroll state. */

    private val tracker = SkyHanniItemTracker(
        "Double or Nothing Tracker",
        ::Data,
        { it.doubleOrNothingTracker },
        trackerConfig = { config.perTrackerConfig },
    ) {
        drawDisplay(it)
    }

    /**
     * Doubled items live in [items], so the usual hiding, removing and `/shedittracker` work on them.
     * Deleted items live in [deletedItems] and support hiding and removing.
     */
    data class Data(
        @Expose var timesDoubled: Long = 0,
        @Expose var timesDeleted: Long = 0,
        @Expose var deletedItems: MutableMap<NeuInternalName, TrackedItem> = HashMap(),
    ) : ItemTrackerData<SessionUptime.Normal>(SessionUptime.Normal::class) {

        override fun reset() {
            super.reset()
            timesDoubled = 0
            timesDeleted = 0
            deletedItems.clear()
        }

        override fun getDescription(timesGained: Long) = listOf(
            "§7Doubled §a${timesGained.addSeparators()} §7${StringUtils.pluralize(timesGained, "time")}.",
        )

        fun getDeletedDescription(item: TrackedItem) = listOf(
            "§7Deleted §c${item.timesGained.addSeparators()} §7${StringUtils.pluralize(item.timesGained, "time")}.",
            "§7These items are counted as a loss.",
        )

        override fun getCoinName(item: TrackedItem) = "§6Coins"

        override fun getCoinDescription(item: TrackedItem) = listOf(
            "§7Coins doubled by Double or Nothing.",
        )

        fun addDoubled(internalName: NeuInternalName, amount: Int, hidden: Boolean) {
            val item = items.getOrPut(internalName) { TrackedItem(hidden = hidden) }
            item.processAdd(internalName, amount, command = false)
        }

        fun addDeleted(internalName: NeuInternalName, amount: Int, hidden: Boolean) {
            val item = deletedItems.getOrPut(internalName) { TrackedItem(hidden = hidden) }
            item.processAdd(internalName, amount, command = false)
        }
    }

    @HandleEvent
    private fun onChat(event: SkyHanniChatEvent.Allow) {
        if (!isEnabled()) return
        val rolls = readRolls(event.cleanMessage) ?: return
        val values = rolls.map { roll ->
            // Count the roll even if the item name is unknown, so the roll counts stay right.
            tracker.modify { if (roll.doubled) it.timesDoubled++ else it.timesDeleted++ }
            val internalName = roll.internalName ?: return@map null
            val coins = rollValue(internalName, roll.amount)
            if (roll.doubled) addDoubled(internalName, roll.amount) else addDeleted(internalName, roll.amount, coins)
            coins
        }
        // Hide only when every roll in the message has a known price below the limit.
        val allCheap = values.all { it != null && it < config.hideBelowMillions * 1_000_000 }
        val hidden = config.hideCheapMessages && allCheap
        if (hidden) event.blockedReason = "double_or_nothing_cheap"
        // The roll line is gone, so the drop message, the loot summary or one short line shows what happened.
        DoubleOrNothingMessages.onRolls(rolls, hidden)
    }

    private fun addDoubled(internalName: NeuInternalName, amount: Int) {
        // No drop title here: the drop itself already got one, a second title for the double would only repeat it.
        // A new session entry starts with the hidden state the item has in the total.
        val hiddenInTotal = ProfileStorageData.profileSpecific?.doubleOrNothingTracker
            ?.items?.get(internalName)?.hidden ?: false
        tracker.modify { it.addDoubled(internalName, amount, hiddenInTotal) }
    }

    private fun addDeleted(internalName: NeuInternalName, amount: Int, coins: Double?) {
        // Only for a known price: unknown prices would put a title on every cheap delete right after login.
        if (config.deletedTitle && coins != null && coins >= config.deletedTitleMillions * 1_000_000) {
            val amountText = if (amount > 1) "§8${amount.addSeparators()}x " else ""
            val text = "$amountText${internalName.repoItemName} §7(§6${coins.shortFormat()}§7)"
            TitleManager.sendTitle("§c- $text", weight = coins)
            ChatUtils.chat("§cDouble or Nothing deleted: $text")
        }
        // A new session entry starts with the hidden state the item has in the total.
        val hiddenInTotal = ProfileStorageData.profileSpecific?.doubleOrNothingTracker
            ?.deletedItems?.get(internalName)?.hidden ?: false
        tracker.modify { it.addDeleted(internalName, amount, hiddenInTotal) }
    }

    @HandleEvent
    private fun onItemAdd(event: ItemAddEvent) {
        // Only while the tracker is on screen, so editing another tracker does not change this one too.
        if (event.source == ItemAddManager.Source.COMMAND && shouldShowDisplay()) {
            with(tracker) { event.addItemFromEvent() }
        }
    }

    @HandleEvent
    private fun onConfigLoad(event: ConfigLoadEvent) {
        ConditionalUtils.onToggle(config.listMode) { tracker.update() }
    }

    /**
     * The coins a roll is worth, or null while that is not known: the item has no price, or the bazaar prices are not
     * loaded yet (then expensive items would only get their NPC price).
     */
    private fun rollValue(internalName: NeuInternalName, amount: Int): Double? {
        if (HypixelBazaarFetcher.latestProductInformation.isEmpty()) return null
        return tracker.getPricePerOrNull(internalName)?.takeIf { it > 0 }?.times(amount)
    }

    /**
     * The rolls in a chat message, or null if it is not a roll message. One message can hold more than one roll,
     * but nothing else: a player quoting a roll in guild or party chat must not count.
     */
    private fun readRolls(message: String): List<DoubleOrNothingRoll>? {
        val matcher = rollPattern.matcher(message)
        val rolls = mutableListOf<DoubleOrNothingRoll>()
        var end = 0
        while (matcher.find()) {
            if (message.substring(end, matcher.start()).isNotBlank()) return null
            end = matcher.end()
            val amount = matcher.groupOrNull("amount")?.formatInt() ?: 1
            val item = matcher.group("item")
            // Gemstones come with a symbol ("⸕ Flawless Aquamarine Gemstone") that need not be the repo's one. Without it the
            // name lookup builds the right gemstone, with it the lookup can land on the gemstone collection instead.
            // fromItemName reports names the repo does not know yet, so they can be fixed there.
            val stripped = DoubleOrNothingDropText.withoutSymbol(item)
            val withoutSymbol = stripped.takeIf { it != item }?.let { NeuInternalName.fromItemNameOrNull(it) }
            val internalName = (withoutSymbol ?: NeuInternalName.fromItemName(item))
                .takeIf { it != NeuInternalName.MISSING_ITEM && it != NeuInternalName.GEMSTONE_COLLECTION }
            rolls.add(DoubleOrNothingRoll(matcher.group("result") == "DOUBLED", internalName, amount, item))
        }
        if (rolls.isEmpty() || message.substring(end).isNotBlank()) return null
        return rolls
    }

    private fun drawDisplay(data: Data): List<Searchable> = buildList {
        addSearchString("§6§lDouble or Nothing Tracker")

        val rolls = data.timesDoubled + data.timesDeleted
        if (rolls == 0L) {
            addSearchString("§7No drops doubled or deleted yet.")
            return@buildList
        }

        val mode: ListMode = config.listMode.get()
        if (tracker.isInventoryOpen()) {
            addButton(
                label = "List",
                current = mode,
                getName = { it.toString() },
                onChange = { config.listMode.set(it) },
                universe = ListMode.entries,
            )
        }

        val won = tracker.getTotalPrice(data, data.items)
        val lost = tracker.getTotalPrice(data, data.deletedItems)
        add(buildRollLine(data, won, lost))
        when (mode) {
            ListMode.NET -> drawNet(data, this)
            ListMode.DOUBLED -> tracker.drawItems(data, { true }, this)
            ListMode.DELETED -> drawDeleted(data, this)
        }

        addAll(tracker.addTotalProfit(won - lost, rolls, "roll", data.getTotalUptime(), "Rolls"))

        tracker.addPriceFromButton(this)
    }

    private fun buildRollLine(data: Data, won: Double, lost: Double): Searchable {
        val rolls = data.timesDoubled + data.timesDeleted
        val doubledShare = data.timesDoubled.toDouble() / rolls
        return Renderable.hoverTips(
            "§a${data.timesDoubled.addSeparators()} doubled §7· §c${data.timesDeleted.addSeparators()} deleted",
            listOfNotNull(
                "§7Rolls: §e${rolls.addSeparators()}",
                "",
                "§7Doubled: §a${data.timesDoubled.addSeparators()} §7(${doubledShare.formatPercentage()})",
                "§7Won: §a+${won.shortFormat()} coins",
                "",
                "§7Deleted: §c${data.timesDeleted.addSeparators()} §7(${(1 - doubledShare).formatPercentage()})",
                "§7Lost: §c-${lost.shortFormat()} coins",
                "",
                "§7Net: ${(won - lost).formatCoin()} coins",
                mostValuable(data.items)?.let { (item, coins) -> "§7Most won: ${item.repoItemName} §a+${coins.shortFormat()}" },
                mostValuable(data.deletedItems)?.let { (item, coins) -> "§7Most lost: ${item.repoItemName} §c-${coins.shortFormat()}" },
            ),
        ).toSearchable()
    }

    /** The item with the highest total value in [items], hidden items left out. */
    private fun mostValuable(items: Map<NeuInternalName, ItemTrackerData.TrackedItem>): Pair<NeuInternalName, Double>? =
        items.filterValues { !it.hidden }
            .map { (item, tracked) -> item to (tracker.getPricePerOrNull(item) ?: 0.0) * tracked.totalAmount }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }

    private fun drawDeleted(data: Data, list: MutableList<Searchable>) {
        tracker.drawItems(
            data,
            { true },
            list,
            itemsAccessor = { data.deletedItems },
            itemRemover = { internalName, cleanName ->
                tracker.modify { it.deletedItems.remove(internalName) }
                ChatUtils.chat("Removed $cleanName §efrom the deleted items of the Double or Nothing Tracker.")
            },
            itemHider = { internalName, currentlyHidden ->
                tracker.modify { it.deletedItems[internalName]?.hidden = !currentlyHidden }
            },
            getLoreList = { _, item -> data.getDeletedDescription(item) },
            showAsLoss = true,
        )
    }

    /** One row per item: doubled minus deleted. Hiding or removing a row applies to both sides. */
    private fun drawNet(data: Data, list: MutableList<Searchable>) {
        val net = buildNetItems(data)
        tracker.drawItems(
            data,
            { true },
            list,
            itemsAccessor = { net },
            itemRemover = { internalName, cleanName ->
                tracker.modify {
                    it.items.remove(internalName)
                    it.deletedItems.remove(internalName)
                }
                ChatUtils.chat("Removed $cleanName §efrom the Double or Nothing Tracker.")
            },
            itemHider = { internalName, currentlyHidden ->
                tracker.modify {
                    it.items[internalName]?.hidden = !currentlyHidden
                    it.deletedItems[internalName]?.hidden = !currentlyHidden
                }
            },
            getLoreList = { internalName, _ -> getNetDescription(data, internalName) },
            amountText = { internalName, _ -> getNetAmountText(data, internalName) },
            // Big losses belong at the top as much as big wins: only the first rows are visible without scrolling.
            sortKey = { abs(it) },
        )
    }

    private fun buildNetItems(data: Data): Map<NeuInternalName, ItemTrackerData.TrackedItem> {
        val names = data.items.keys + data.deletedItems.keys
        return names.associateWith { internalName ->
            val doubled = data.items[internalName]
            val deleted = data.deletedItems[internalName]
            ItemTrackerData.TrackedItem(
                timesGained = (doubled?.timesGained ?: 0) + (deleted?.timesGained ?: 0),
                totalAmount = (doubled?.totalAmount ?: 0) - (deleted?.totalAmount ?: 0),
                hidden = doubled?.hidden ?: deleted?.hidden ?: false,
                lastTimeUpdated = maxOf(
                    doubled?.lastTimeUpdated ?: SimpleTimeMark.farPast(),
                    deleted?.lastTimeUpdated ?: SimpleTimeMark.farPast(),
                ),
            )
        }
    }

    /** Both sides instead of the difference: "+1 -1" rather than "0x", short from 1k on. The row tooltip has exact numbers. */
    private fun getNetAmountText(data: Data, internalName: NeuInternalName): String {
        val doubled = data.items[internalName]?.totalAmount ?: 0
        val deleted = data.deletedItems[internalName]?.totalAmount ?: 0
        return listOfNotNull(
            "§a+${doubled.shortFormat()}".takeIf { doubled > 0 },
            "§c-${deleted.shortFormat()}".takeIf { deleted > 0 },
        ).joinToString(" ").ifEmpty { "§70" }
    }

    private fun getNetDescription(data: Data, internalName: NeuInternalName): List<String> {
        val doubled = data.items[internalName]
        val deleted = data.deletedItems[internalName]
        return listOf(
            "§7Doubled: §a+${(doubled?.totalAmount ?: 0).addSeparators()} " +
                "§7(${StringUtils.pluralize(doubled?.timesGained ?: 0L, "roll", withNumber = true)})",
            "§7Deleted: §c-${(deleted?.totalAmount ?: 0).addSeparators()} " +
                "§7(${StringUtils.pluralize(deleted?.timesGained ?: 0L, "roll", withNumber = true)})",
        )
    }

    init {
        tracker.initRenderer({ config.position }) { shouldShowDisplay() }
    }

    private fun shouldShowDisplay(): Boolean {
        if (!isEnabled()) return false
        if (config.onlyWhileWearing && InventoryUtils.getHelmet()?.getInternalName() != HELMET) return false
        return true
    }

    @HandleEvent
    private fun onCommandRegistration(event: CommandRegistrationEvent) {
        event.registerBrigadier("shresetdoubleornothingtracker") {
            description = "Resets the Double or Nothing Tracker."
            category = CommandCategory.USERS_RESET
            simpleCallback { tracker.resetCommand() }
        }
    }

    private fun isEnabled() = SkyBlockUtils.inSkyBlock && config.enabled
}
