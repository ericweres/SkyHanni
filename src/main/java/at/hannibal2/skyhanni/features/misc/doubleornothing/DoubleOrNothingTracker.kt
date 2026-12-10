package at.hannibal2.skyhanni.features.misc.doubleornothing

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

@SkyHanniModule
object DoubleOrNothingTracker {

    private val config get() = SkyHanniMod.feature.misc.doubleOrNothingTracker
    private val patternGroup = RepoPattern.group("misc.doubleornothing")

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

    private val tracker = SkyHanniItemTracker(
        "Double or Nothing Tracker",
        ::Data,
        { it.doubleOrNothingTracker },
        trackerConfig = { config.perTrackerConfig },
    ) {
        drawDisplay(it)
    }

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
            tracker.modify { if (roll.doubled) it.timesDoubled++ else it.timesDeleted++ }
            val internalName = roll.internalName ?: return@map null
            val coins = rollValue(internalName, roll.amount)
            if (roll.doubled) addDoubled(internalName, roll.amount) else addDeleted(internalName, roll.amount)
            coins
        }
        val expensive = config.expensiveMillions * 1_000_000
        val titles = if (config.deletedTitle) expensiveDeletes(rolls, values, expensive) else emptyList()
        val allCheap = values.all { it != null && it < expensive }
        // Each title comes with a SkyHanni line, which takes the place of the WOMP WOMP line.
        if (config.hideRollMessages && allCheap) event.blockedReason = "double_or_nothing_cheap"
        else if (titles.size == rolls.size) event.blockedReason = "double_or_nothing_title"
        for ((roll, coins) in titles) sendDeletedTitle(roll, coins)
        if (config.showResults) DoubleOrNothingMessages.onRolls(rolls)
    }

    // No title: the drop itself already has one.
    private fun addDoubled(internalName: NeuInternalName, amount: Int) {
        val hidden = isHidden(internalName)
        tracker.modify { it.addDoubled(internalName, amount, hidden) }
    }

    private fun addDeleted(internalName: NeuInternalName, amount: Int) {
        val hidden = isHidden(internalName)
        tracker.modify { it.addDeleted(internalName, amount, hidden) }
    }

    // The Net list hides both sides of an item, so a side that is added later starts hidden too.
    private fun isHidden(internalName: NeuInternalName): Boolean {
        val total = ProfileStorageData.profileSpecific?.doubleOrNothingTracker ?: return false
        return total.items[internalName]?.hidden ?: total.deletedItems[internalName]?.hidden ?: false
    }

    // Unknown prices right after login would otherwise put a title on every cheap delete.
    private fun expensiveDeletes(
        rolls: List<DoubleOrNothingRoll>,
        values: List<Double?>,
        expensive: Double,
    ): List<Pair<DoubleOrNothingRoll, Double>> = rolls.zip(values).mapNotNull { (roll, coins) ->
        if (roll.doubled || roll.internalName == null || coins == null || coins < expensive) null else roll to coins
    }

    private fun sendDeletedTitle(roll: DoubleOrNothingRoll, coins: Double) {
        val internalName = roll.internalName ?: return
        val amountText = if (roll.amount > 1) "§8${roll.amount.addSeparators()}x " else ""
        val text = "$amountText${internalName.repoItemName} §c-${coins.shortFormat()}"
        TitleManager.sendTitle(text, weight = coins)
        ChatUtils.notifyOrDisable("§eDouble or Nothing deleted $text", config::deletedTitle)
    }

    @HandleEvent
    private fun onItemAdd(event: ItemAddEvent) {
        // Otherwise editing another tracker would change this one too.
        if (event.source == ItemAddManager.Source.COMMAND && shouldShowDisplay()) {
            with(tracker) { event.addItemFromEvent() }
        }
    }

    @HandleEvent
    private fun onConfigLoad(event: ConfigLoadEvent) {
        ConditionalUtils.onToggle(config.listMode) { tracker.update() }
    }

    // Null until bazaar prices are loaded, or expensive items would only get their NPC price.
    private fun rollValue(internalName: NeuInternalName, amount: Int): Double? {
        if (HypixelBazaarFetcher.latestProductInformation.isEmpty()) return null
        return tracker.getPricePerOrNull(internalName)?.takeIf { it > 0 }?.times(amount)
    }

    // One message can hold several rolls but nothing else, so a roll quoted in guild or party chat does not count.
    private fun readRolls(message: String): List<DoubleOrNothingRoll>? {
        val matcher = rollPattern.matcher(message)
        val rolls = mutableListOf<DoubleOrNothingRoll>()
        var end = 0
        while (matcher.find()) {
            if (message.substring(end, matcher.start()).isNotBlank()) return null
            end = matcher.end()
            val amount = matcher.groupOrNull("amount")?.formatInt() ?: 1
            val item = matcher.group("item")
            // With its symbol ("⸕ Flawless Aquamarine Gemstone") a gemstone can resolve to the gemstone collection.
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
