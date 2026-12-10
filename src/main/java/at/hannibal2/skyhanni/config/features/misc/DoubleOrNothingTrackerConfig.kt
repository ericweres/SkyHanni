package at.hannibal2.skyhanni.config.features.misc

import at.hannibal2.skyhanni.config.FeatureToggle
import at.hannibal2.skyhanni.config.core.config.Position
import at.hannibal2.skyhanni.config.features.misc.tracker.individual.IndividualItemTrackerConfig
import com.google.gson.annotations.Expose
import io.github.notenoughupdates.moulconfig.annotations.Accordion
import io.github.notenoughupdates.moulconfig.annotations.ConfigEditorBoolean
import io.github.notenoughupdates.moulconfig.annotations.ConfigEditorDropdown
import io.github.notenoughupdates.moulconfig.annotations.ConfigEditorSlider
import io.github.notenoughupdates.moulconfig.annotations.ConfigLink
import io.github.notenoughupdates.moulconfig.annotations.ConfigOption
import io.github.notenoughupdates.moulconfig.observer.Property

class DoubleOrNothingTrackerConfig {
    @Expose
    @ConfigOption(name = "Enabled", desc = "Track drops the High Class Archfiend Helmet doubled or deleted.")
    @ConfigEditorBoolean
    @FeatureToggle
    var enabled: Boolean = false

    @Expose
    @ConfigOption(name = "Only While Wearing", desc = "Only show the tracker while wearing the helmet.")
    @ConfigEditorBoolean
    var onlyWhileWearing: Boolean = true

    @Expose
    @ConfigOption(name = "List Mode", desc = "Net: doubled and deleted amounts per item.\nDoubled/Deleted: only that side.")
    @ConfigEditorDropdown
    val listMode: Property<ListMode> = Property.of(ListMode.NET)

    enum class ListMode(private val displayName: String) {
        NET("§eNet"),
        DOUBLED("§aDoubled"),
        DELETED("§cDeleted"),
        ;

        override fun toString() = displayName
    }

    @Expose
    @ConfigOption(name = "Show Results", desc = "Show the amount before and after the roll on the drop message or loot list.")
    @ConfigEditorBoolean
    var showResults: Boolean = true

    @Expose
    @ConfigOption(name = "Hide Roll Messages", desc = "Hide JACKPOT/WOMP WOMP messages below the hide value.")
    @ConfigEditorBoolean
    var hideRollMessages: Boolean = true

    @Expose
    @ConfigOption(name = "Hide Value", desc = "Hide roll messages worth less than this, in millions of coins.")
    @ConfigEditorSlider(minValue = 0f, maxValue = 50f, minStep = 0.1f)
    var hideBelowMillions: Double = 5.0

    @Expose
    @ConfigOption(name = "Deleted Title", desc = "Show a title for deleted drops above the title value.")
    @ConfigEditorBoolean
    var deletedTitle: Boolean = false

    @Expose
    @ConfigOption(name = "Title Value", desc = "Show the title for deleted drops worth at least this, in millions of coins.")
    @ConfigEditorSlider(minValue = 0f, maxValue = 50f, minStep = 0.1f)
    var deletedTitleMillions: Double = 1.0

    @Expose
    @ConfigOption(name = "Tracker Settings", desc = "")
    @Accordion
    val perTrackerConfig: IndividualItemTrackerConfig = IndividualItemTrackerConfig()

    @Expose
    @ConfigLink(owner = DoubleOrNothingTrackerConfig::class, field = "enabled")
    val position: Position = Position(20, 220)
}
