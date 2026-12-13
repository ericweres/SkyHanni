package at.hannibal2.skyhanni.features.misc.doubleornothing

import at.hannibal2.skyhanni.SkyHanniMod
import at.hannibal2.skyhanni.api.event.HandleEvent
import at.hannibal2.skyhanni.config.commands.CommandCategory
import at.hannibal2.skyhanni.config.commands.CommandRegistrationEvent
import at.hannibal2.skyhanni.data.HypixelData
import at.hannibal2.skyhanni.skyhannimodule.SkyHanniModule
import at.hannibal2.skyhanni.utils.ChatUtils
import at.hannibal2.skyhanni.utils.DelayedRun
import at.hannibal2.skyhanni.utils.NumberUtil.addSeparators
import at.hannibal2.skyhanni.utils.SimpleTimeMark
import at.hannibal2.skyhanni.utils.SkyBlockUtils
import at.hannibal2.skyhanni.utils.StringUtils.removeColor
import at.hannibal2.skyhanni.utils.system.PlatformUtils
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes

/**
 * One-time import of Double or Nothing rolls from the chat logs, for the time before the tracker existed.
 * Kept on its own branch, it is not part of the feature.
 *
 * SkyHanni's own chat logs (logs/skyhanni/<date>/<time>/chat/all.log) have the color codes and also the roll
 * messages that the tracker hid, but they expire after some days. Minecraft's logs (latest.log and the older
 * .log.gz files in logs) go back further. A Minecraft log of a game that also has a SkyHanni log is skipped.
 */
@SkyHanniModule
object DoubleOrNothingLogImport {

    internal class LogMessage(val second: Int, val formatted: String, val profile: String?) {
        val clean = formatted.removeColor()
    }

    internal class LogFile(val file: File, val rolls: List<LogMessage>)

    private class Found(val skyHanniFiles: Int, val minecraftFiles: Int, val skippedMinecraftFiles: Int, val rolls: List<LogMessage>)

    /** [record] starts any entry of the log, [chat] a chat message with its time and text. */
    internal class LogFormat(val record: Regex, val chat: Regex)

    // "12:34:56 [allowed] message", the reason is "allowed" or why SkyHanni hid it. The log has only chat.
    private val skyHanniLine = Regex("^(\\d\\d):(\\d\\d):(\\d\\d) \\[[^\\]]+\\] (.*)$")
    internal val skyHanniFormat = LogFormat(skyHanniLine, skyHanniLine)

    // "[12:34:56] [Render thread/INFO]: [System] [CHAT] message", some launchers add more to the first brackets.
    internal val minecraftFormat = LogFormat(
        Regex("^\\[[^\\]]*?\\d\\d:\\d\\d:\\d\\d"),
        Regex("^\\[[^\\]]*?(\\d\\d):(\\d\\d):(\\d\\d)[^\\]]*\\].*?\\[CHAT\\] (.*)$"),
    )

    // Rolls are short, so a longer message is no roll and needs no more lines.
    private const val MAX_MESSAGE_LENGTH = 2000
    private val profileLine = Regex(
        "^(?:You are playing on profile|Your profile was changed to): (?<profile>.+?)(?: \\(Co-op\\))?$",
        RegexOption.IGNORE_CASE,
    )

    private var running = false

    private fun start() {
        if (running) {
            ChatUtils.userError("The import is still reading the logs.")
            return
        }
        val profile = HypixelData.profileName
        if (!SkyBlockUtils.inSkyBlock || profile.isEmpty()) {
            ChatUtils.userError("Join SkyBlock on the profile to import to first.")
            return
        }
        running = true
        ChatUtils.chat("Reading the chat logs for Double or Nothing rolls...")
        SkyHanniMod.launchIOCoroutine("double or nothing log import", timeout = 5.minutes) {
            try {
                val found = findRolls()
                DelayedRun.runNextTick { showSummary(found, profile) }
            } finally {
                running = false
            }
        }
    }

    private fun findRolls(): Found {
        val skyHanni = SkyHanniMod.logsDir.walkTopDown()
            .filter { it.isFile && it.parentFile.name == "chat" && it.name.startsWith("all.log") && !it.name.endsWith(".lck") }
            .map { LogFile(it, readLog(it, skyHanniFormat)) }
            .toList()
        val minecraft = PlatformUtils.logsDir.toFile().listFiles().orEmpty()
            .filter { it.isFile && (it.name == "latest.log" || (it.name.endsWith(".log.gz") && !it.name.startsWith("debug"))) }
            .map { LogFile(it, readLog(it, minecraftFormat)) }
        val newMinecraft = minecraft.filter { log -> skyHanni.none { covers(it, log) } }
        val rolls = (skyHanni + newMinecraft).flatMap { it.rolls }
        return Found(skyHanni.size, minecraft.size, minecraft.size - newMinecraft.size, rolls)
    }

    // The same game: most of its rolls are in the SkyHanni log at the same time, give or take a second.
    internal fun covers(skyHanni: LogFile, minecraft: LogFile): Boolean {
        if (minecraft.rolls.isEmpty()) return false
        val times = skyHanni.rolls.groupBy({ it.clean }, { it.second })
        val matches = minecraft.rolls.count { roll -> times[roll.clean]?.any { abs(it - roll.second) <= 1 } == true }
        return matches > 0 && matches * 2 >= minecraft.rolls.size
    }

    // Reads line by line and keeps only the rolls: a log can be hundreds of megabytes.
    internal fun readLog(file: File, format: LogFormat): List<LogMessage> {
        var profile: String? = null
        val rolls = mutableListOf<LogMessage>()
        var second = 0
        var text: StringBuilder? = null

        fun finishMessage() {
            val current = text ?: return
            text = null
            val message = LogMessage(second, current.toString().removePrefix("§r"), profile)
            val profileMatch = profileLine.find(message.clean.trim())
            if (profileMatch != null) {
                profile = profileMatch.groups["profile"]?.value?.trim()?.lowercase()
            } else if ("You just DOUBLED" in message.clean || "You just DELETED" in message.clean) {
                rolls.add(message)
            }
        }

        val stream = file.inputStream().let { if (file.name.endsWith(".gz")) GZIPInputStream(it) else it }
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val chat = format.chat.find(line)
                if (chat != null) {
                    finishMessage()
                    val (hours, minutes, seconds, message) = chat.destructured
                    second = hours.toInt() * 3600 + minutes.toInt() * 60 + seconds.toInt()
                    text = StringBuilder(message)
                } else if (format.record.containsMatchIn(line)) {
                    // Any other log output ends the chat message.
                    finishMessage()
                } else {
                    // A chat message with line breaks continues without a time.
                    text?.takeIf { it.length < MAX_MESSAGE_LENGTH }?.append('\n')?.append(line)
                }
            }
        }
        finishMessage()
        return rolls
    }

    private fun showSummary(found: Found, profile: String) {
        // Rolls quoted in guild or party chat are not rolls.
        val rolls = found.rolls.filter { DoubleOrNothingTracker.readRolls(it.clean, it.formatted) != null }
        val byProfile = rolls.groupBy { it.profile }
        val own = byProfile[profile].orEmpty()
        val unknown = byProfile[null].orEmpty()
        ChatUtils.chat(
            "Found §b${rolls.size.addSeparators()} §erolls in §b${found.skyHanniFiles} §eSkyHanni logs and " +
                "§b${found.minecraftFiles - found.skippedMinecraftFiles} §eMinecraft logs " +
                "(§b${found.skippedMinecraftFiles} §eMinecraft logs skipped, they are in the SkyHanni logs).",
        )
        for ((name, rolls) in byProfile) {
            ChatUtils.chat(" §7- ${name ?: "no profile in the log"}: §b${rolls.size.addSeparators()}", prefix = false)
        }
        if (own.isEmpty() && unknown.isEmpty()) {
            ChatUtils.userError("No rolls found for the profile §b$profile§c.")
            return
        }
        val expireAt = SimpleTimeMark.now() + 2.minutes
        if (own.isNotEmpty()) {
            ChatUtils.clickableChat(
                "Click to replace the Double or Nothing Tracker total of this profile with the " +
                    "§b${own.size.addSeparators()} §erolls of §b$profile§e.",
                onClick = { import(own) },
                hover = "§eThe current total is replaced, so rolls the tracker already counted are not counted twice.",
                expireAt = expireAt,
                oneTimeClick = true,
            )
        }
        if (unknown.isNotEmpty()) {
            ChatUtils.clickableChat(
                "Click to do the same, and also count the §b${unknown.size.addSeparators()} §erolls from logs " +
                    "that do not say the profile as §b$profile§e.",
                onClick = { import(own + unknown) },
                hover = "§eOnly if you played on no other profile while these were sent.",
                expireAt = expireAt,
                oneTimeClick = true,
            )
        }
    }

    private fun import(messages: List<LogMessage>) {
        val rolls = messages.flatMap { DoubleOrNothingTracker.readRolls(it.clean, it.formatted).orEmpty() }
        DoubleOrNothingTracker.replaceTotal(rolls)
        val unknownItems = rolls.filter { it.internalName == null }.map { it.name }.distinct()
        ChatUtils.chat(
            "Imported §b${rolls.size.addSeparators()} §erolls: §a${rolls.count { it.doubled }.addSeparators()} doubled§e, " +
                "§c${rolls.count { !it.doubled }.addSeparators()} deleted§e.",
        )
        if (unknownItems.isNotEmpty()) {
            ChatUtils.chat("Counted as rolls, but no item found for: §f${unknownItems.joinToString("§7, §f")}")
        }
    }

    @HandleEvent
    private fun onCommandRegistration(event: CommandRegistrationEvent) {
        event.registerBrigadier("shimportdoubleornothing") {
            description = "Imports Double or Nothing rolls from your chat logs into the tracker."
            category = CommandCategory.USERS_ACTIVE
            simpleCallback { start() }
        }
    }
}
