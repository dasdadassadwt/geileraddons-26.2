package geiler.addons.client.presentation

import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.tablist.CompactTabList
import geiler.addons.client.tree.ChatText
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.contents.NbtContents
import net.minecraft.network.chat.contents.PlainTextContents
import net.minecraft.network.chat.contents.ScoreContents
import net.minecraft.network.chat.contents.SelectorContents
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.resources.Identifier
import net.minecraft.util.StringDecomposer
import java.util.ArrayList
import java.util.Locale
import java.util.Optional
import java.util.UUID

/**
 * Inserts the crisp GeilerAddons bitmap font icon (`\uE047` in `geileraddons:mod_badge`) right before
 * registered mod users' names in nametags, tab list, and chat.
 */
object ModUserBadge {
    const val BADGE_CHAR = '\uE047'
    const val BADGE_GLYPH = "\uE047"

    private const val MAX_CACHE_ENTRIES = 2048
    private const val MAX_LEGACY_CACHE_ENTRIES = 512

    private val BADGE_FONT = FontDescription.Resource(Identifier.fromNamespaceAndPath("geileraddons", "mod_badge"))
    private val BADGE_BASE_STYLE: Style = Style.EMPTY
        .withFont(BADGE_FONT)
        .withColor(0xFFFFFF)
        .withShadowColor(0)
        .withBold(false)
        .withItalic(false)
        .withUnderlined(false)
        .withStrikethrough(false)
        .withObfuscated(false)
    private val SPACE_BASE_STYLE: Style = Style.EMPTY
        .withBold(false)
        .withItalic(false)
        .withUnderlined(false)
        .withStrikethrough(false)
        .withObfuscated(false)

    private val chatCache = WeakIdentityCache<Component, CachedComponent>(MAX_CACHE_ENTRIES)
    private val tabCache = WeakIdentityCache<Component, CachedComponent>(MAX_CACHE_ENTRIES)
    private val compactTabCache = LinkedHashMap<String, Component>(64, 0.75f, true)

    private var lastCacheRevision = Long.MIN_VALUE

    private data class CachedComponent(val revision: Long, val value: Component?)

    @JvmStatic
    fun isEnabled(): Boolean = GeneralModule.INSTANCE.modUserIcon().value()

    @JvmStatic
    fun chatPresentationRevision(): Long {
        val enabledBit = if (isEnabled()) 1L else 0L
        return (ModUserRegistry.revision() shl 2) or enabledBit
    }

    @JvmStatic
    fun hasActiveBadges(): Boolean = isEnabled() && ModUserRegistry.knownUsernamesLower().isNotEmpty()

    @JvmStatic
    fun chatMessageHasBadge(message: Component?): Boolean {
        if (!isEnabled() || message == null) return false
        val names = ModUserRegistry.knownUsernamesLower()
        if (names.isEmpty()) return false
        return mayContainAnyToken(message, names)
    }

    /** Prefixes the badge right before [playerName] on an entity nametag when the player is a mod user. */
    @JvmStatic
    fun decorateNameTag(uuid: UUID?, playerName: String?, source: Component?): Component? {
        if (!isEnabled() || source == null) return source
        if (!ModUserRegistry.isModUser(uuid, playerName)) return source
        return prefixPlayerComponent(source, playerName)
    }

    /** Prefixes the badge on vanilla tab entries (normal servers and Hypixel SkyBlock `!`-prefixed rows). */
    @JvmStatic
    fun decorateTabPlayer(uuid: UUID?, profileName: String?, source: Component?): Component? {
        if (!isEnabled() || source == null) return source
        val rev = chatPresentationRevision()
        syncCaches(rev)
        if (ModUserRegistry.isModUser(uuid, profileName)) {
            val cached = tabCache[source]
            if (cached != null && cached.revision == rev) return cached.value ?: source
            val decorated = prefixPlayerComponent(source, profileName)
            tabCache[source] = CachedComponent(rev, if (decorated === source) null else decorated)
            return decorated
        }
        if (profileName != null && profileName.startsWith("!")) {
            val names = ModUserRegistry.knownUsernamesLower()
            if (names.isEmpty()) return source
            val cached = tabCache[source]
            if (cached != null && cached.revision == rev) return cached.value ?: source
            val decorated = decorateSkyblockTabRow(source, names)
            tabCache[source] = CachedComponent(rev, if (decorated === source) null else decorated)
            return decorated
        }
        return source
    }

    /** Prefixes the badge before every registered mod user's name in a chat component. */
    @JvmStatic
    fun decorateChat(source: Component?): Component? {
        if (!isEnabled() || source == null) return source
        val names = ModUserRegistry.knownUsernamesLower()
        if (names.isEmpty()) return source
        val rev = chatPresentationRevision()
        syncCaches(rev)
        val cached = chatCache[source]
        if (cached != null && cached.revision == rev) return cached.value ?: source
        if (!mayContainAnyToken(source, names)) {
            chatCache[source] = CachedComponent(rev, null)
            return source
        }
        val decorated = insertBadges(source, names)
        chatCache[source] = CachedComponent(rev, if (decorated === source) null else decorated)
        return decorated
    }

    /** Builds a component for Compact Tab List player rows with the badge inserted right before [username]. */
    @JvmStatic
    fun decorateCompactTabLine(uuid: UUID?, username: String?, legacyText: String): Component {
        if (!isEnabled() || username.isNullOrEmpty() || !ModUserRegistry.isModUser(uuid, username)) {
            return Component.literal(legacyText)
        }
        val rev = chatPresentationRevision()
        syncCaches(rev)
        val key = "$username\u0000$legacyText"
        compactTabCache[key]?.let { return it }
        val result = decorateLegacyText(legacyText, setOf(username.lowercase(Locale.ROOT)), fallbackPrepend = true)
        if (compactTabCache.size >= MAX_LEGACY_CACHE_ENTRIES) {
            val first = compactTabCache.keys.iterator()
            if (first.hasNext()) {
                first.next()
                first.remove()
            }
        }
        compactTabCache[key] = result
        return result
    }

    @JvmStatic
    fun badgePrefix(targetStyle: Style): MutableComponent {
        val iconStyle = BADGE_BASE_STYLE
            .withClickEvent(targetStyle.clickEvent)
            .withHoverEvent(targetStyle.hoverEvent)
        val spaceStyle = SPACE_BASE_STYLE
            .withClickEvent(targetStyle.clickEvent)
            .withHoverEvent(targetStyle.hoverEvent)
        return Component.empty()
            .append(Component.literal(BADGE_GLYPH).withStyle(iconStyle))
            .append(Component.literal(" ").withStyle(spaceStyle))
    }

    private fun syncCaches(revision: Long) {
        if (revision == lastCacheRevision) return
        chatCache.clear()
        tabCache.clear()
        compactTabCache.clear()
        lastCacheRevision = revision
    }

    private fun decorateSkyblockTabRow(source: Component, names: Set<String>): Component {
        val plain = ChatText.stripSection(source.string)
        val match = CompactTabList.USERNAME.find(plain)
        if (match != null) {
            val extracted = match.groups["username"]?.value ?: return source
            val lower = extracted.lowercase(Locale.ROOT)
            if (!names.contains(lower)) return source
            return insertBadges(source, setOf(lower))
        }
        if (plain.indexOf(':') >= 0) return source
        if (!mayContainAnyToken(source, names)) return source
        return insertBadges(source, names)
    }

    private fun prefixPlayerComponent(source: Component, playerName: String?): Component {
        if (containsBadge(source)) return source
        val cleanName = playerName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            val inserted = insertBadges(source, setOf(cleanName.lowercase(Locale.ROOT)))
            if (inserted !== source) return inserted
        }
        return badgePrefix(source.style).append(source)
    }

    private fun containsBadge(component: Component): Boolean {
        var found = false
        try {
            component.visit({ _, text ->
                if (text.indexOf(BADGE_CHAR) >= 0) {
                    found = true
                    Optional.of(Unit)
                } else {
                    Optional.empty()
                }
            }, Style.EMPTY)
        } catch (_: RuntimeException) {
            return false
        }
        return found
    }

    private fun insertBadges(
        source: Component,
        targetNamesLower: Set<String>,
        tailEndsWithBadge: BooleanArray = BooleanArray(1),
    ): Component {
        val contents = source.contents
        if (contents is ScoreContents || contents is SelectorContents || contents is NbtContents) {
            tailEndsWithBadge[0] = false
            return rewriteSiblingsOnly(source, targetNamesLower, tailEndsWithBadge)
        }

        var changed = false
        val rewrittenBase: MutableComponent = when (contents) {
            is PlainTextContents -> {
                val raw = contents.text()
                val rewritten = rewritePlainLeaf(raw, source.style, targetNamesLower, tailEndsWithBadge[0])
                updateTailEndsWithBadge(raw, tailEndsWithBadge)
                if (rewritten != null) {
                    changed = true
                    rewritten
                } else {
                    source.plainCopy().setStyle(source.style)
                }
            }
            is TranslatableContents -> {
                tailEndsWithBadge[0] = false
                val args = contents.args
                val newArgs = args.clone()
                var argsChanged = false
                for (i in args.indices) {
                    val arg = args[i]
                    if (arg is Component) {
                        val sub = insertBadges(arg, targetNamesLower, BooleanArray(1))
                        if (sub !== arg) {
                            newArgs[i] = sub
                            argsChanged = true
                        }
                    } else if (arg is String) {
                        val sub = rewritePlainLeaf(arg, source.style, targetNamesLower, false)
                        if (sub != null) {
                            newArgs[i] = sub
                            argsChanged = true
                        }
                    }
                }
                if (argsChanged) {
                    changed = true
                    MutableComponent.create(TranslatableContents(contents.key, contents.fallback, newArgs))
                        .setStyle(source.style)
                } else {
                    source.plainCopy().setStyle(source.style)
                }
            }
            else -> {
                tailEndsWithBadge[0] = false
                source.plainCopy().setStyle(source.style)
            }
        }

        val siblings = source.siblings
        if (siblings.isEmpty()) {
            return if (changed) rewrittenBase else source
        }
        val rewrittenSiblings = ArrayList<Component>(siblings.size)
        var siblingChanged = false
        for (sibling in siblings) {
            val sub = insertBadges(sibling, targetNamesLower, tailEndsWithBadge)
            rewrittenSiblings.add(sub)
            if (sub !== sibling) siblingChanged = true
        }
        if (!changed && !siblingChanged) return source
        for (sibling in rewrittenSiblings) rewrittenBase.append(sibling)
        return rewrittenBase
    }

    private fun rewriteSiblingsOnly(
        source: Component,
        targetNamesLower: Set<String>,
        tailEndsWithBadge: BooleanArray,
    ): Component {
        val siblings = source.siblings
        if (siblings.isEmpty()) return source
        val rewrittenSiblings = ArrayList<Component>(siblings.size)
        var siblingChanged = false
        for (sibling in siblings) {
            val sub = insertBadges(sibling, targetNamesLower, tailEndsWithBadge)
            rewrittenSiblings.add(sub)
            if (sub !== sibling) siblingChanged = true
        }
        if (!siblingChanged) return source
        val result = source.plainCopy().setStyle(source.style)
        for (sibling in rewrittenSiblings) result.append(sibling)
        return result
    }

    private fun updateTailEndsWithBadge(raw: String, tailEndsWithBadge: BooleanArray) {
        var i = 0
        val n = raw.length
        while (i < n) {
            val fmt = legacyFormattingLength(raw, i)
            if (fmt > 0) {
                i += fmt
                continue
            }
            val ch = raw[i]
            if (ch != ' ') {
                tailEndsWithBadge[0] = (ch == BADGE_CHAR)
            }
            i++
        }
    }

    private fun rewritePlainLeaf(
        text: String,
        baseStyle: Style,
        targetNamesLower: Set<String>,
        prevEndedWithBadge: Boolean,
    ): MutableComponent? {
        if (text.isEmpty() || !containsCandidateToken(text, targetNamesLower)) return null
        val runs = splitStyledRuns(text, baseStyle)
        if (runs.isEmpty()) return null

        val joined = StringBuilder(text.length)
        val runEnds = IntArray(runs.size)
        for (i in runs.indices) {
            joined.append(runs[i].text)
            runEnds[i] = joined.length
        }
        val visible = joined.toString()
        val matchStarts = findMatchStarts(visible, targetNamesLower, prevEndedWithBadge)
        if (matchStarts.isEmpty()) return null

        val out = Component.empty()
        var cursor = 0
        var runIndex = 0
        for (matchStart in matchStarts) {
            appendRange(out, runs, runEnds, cursor, matchStart)
            while (runIndex < runs.size && runEnds[runIndex] <= matchStart) runIndex++
            val matchStyle = if (runIndex < runs.size) runs[runIndex].style else baseStyle
            out.append(badgePrefix(matchStyle))
            cursor = matchStart
        }
        appendRange(out, runs, runEnds, cursor, visible.length)
        return out
    }

    private fun decorateLegacyText(
        legacyText: String,
        targetNamesLower: Set<String>,
        fallbackPrepend: Boolean,
    ): Component {
        if (legacyText.indexOf(BADGE_CHAR) >= 0) return Component.literal(legacyText)
        val rewritten = rewritePlainLeaf(legacyText, Style.EMPTY, targetNamesLower, false)
        if (rewritten != null) return rewritten
        if (!fallbackPrepend) return Component.literal(legacyText)
        return badgePrefix(Style.EMPTY).append(Component.literal(legacyText))
    }

    private data class StyledRun(val text: String, val style: Style)

    private fun splitStyledRuns(text: String, baseStyle: Style): List<StyledRun> {
        if (text.indexOf('\u00a7') < 0) return listOf(StyledRun(text, baseStyle))
        val runs = ArrayList<StyledRun>()
        val buf = StringBuilder()
        var currentStyle: Style? = null
        StringDecomposer.iterateFormatted(text, baseStyle) { _, style, codePoint ->
            if (currentStyle != null && currentStyle != style) {
                runs.add(StyledRun(buf.toString(), currentStyle!!))
                buf.setLength(0)
            }
            currentStyle = style
            buf.appendCodePoint(codePoint)
            true
        }
        val finalStyle = currentStyle
        if (buf.isNotEmpty() && finalStyle != null) {
            runs.add(StyledRun(buf.toString(), finalStyle))
        }
        return runs
    }

    private fun appendRange(
        out: MutableComponent,
        runs: List<StyledRun>,
        runEnds: IntArray,
        start: Int,
        end: Int,
    ) {
        if (start >= end) return
        var runStart = 0
        for (i in runs.indices) {
            val runEnd = runEnds[i]
            if (runEnd > start && runStart < end) {
                val from = maxOf(start, runStart) - runStart
                val to = minOf(end, runEnd) - runStart
                if (from < to) {
                    out.append(Component.literal(runs[i].text.substring(from, to)).withStyle(runs[i].style))
                }
            }
            runStart = runEnd
            if (runStart >= end) break
        }
    }

    private fun findMatchStarts(
        visible: String,
        targetNamesLower: Set<String>,
        prevEndedWithBadge: Boolean,
    ): List<Int> {
        val starts = ArrayList<Int>(2)
        var i = 0
        while (i < visible.length) {
            if (!isUsernameChar(visible[i])) {
                i++
                continue
            }
            val start = i
            while (i < visible.length && isUsernameChar(visible[i])) i++
            val end = i
            val tokenLen = end - start
            if (tokenLen in 1..16) {
                val token = visible.substring(start, end).lowercase(Locale.ROOT)
                if (targetNamesLower.contains(token) && !alreadyPrecededByBadge(visible, start, prevEndedWithBadge)) {
                    starts.add(start)
                }
            }
        }
        return starts
    }

    private fun alreadyPrecededByBadge(visible: String, tokenStart: Int, prevEndedWithBadge: Boolean): Boolean {
        var idx = tokenStart - 1
        while (idx >= 0 && visible[idx] == ' ') idx--
        if (idx < 0) return prevEndedWithBadge
        return visible[idx] == BADGE_CHAR
    }

    private fun mayContainAnyToken(source: Component, namesLower: Set<String>): Boolean {
        val visible = StringBuilder()
        try {
            source.visit({ _, text ->
                visible.append(text)
                Optional.empty<Unit>()
            }, Style.EMPTY)
        } catch (_: RuntimeException) {
            return false
        }
        return containsCandidateToken(visible, namesLower)
    }

    private fun containsCandidateToken(text: CharSequence, namesLower: Set<String>): Boolean {
        var i = 0
        val n = text.length
        while (i < n) {
            val fmt = legacyFormattingLength(text, i)
            if (fmt > 0) {
                i += fmt
                continue
            }
            if (!isUsernameChar(text[i])) {
                i++
                continue
            }
            val token = StringBuilder(16)
            var overflow = false
            while (i < n) {
                val innerFmt = legacyFormattingLength(text, i)
                if (innerFmt > 0) {
                    i += innerFmt
                    continue
                }
                val ch = text[i]
                if (!isUsernameChar(ch)) break
                if (token.length < 16) token.append(ch) else overflow = true
                i++
            }
            if (!overflow && token.isNotEmpty() && namesLower.contains(token.toString().lowercase(Locale.ROOT))) {
                return true
            }
        }
        return false
    }

    private fun isUsernameChar(c: Char): Boolean =
        (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '_'

    private fun legacyFormattingLength(text: CharSequence, offset: Int): Int {
        if (offset + 1 >= text.length || text[offset] != '\u00a7') return 0
        val code = Character.toLowerCase(text[offset + 1])
        if (code == 'x') {
            var cursor = offset + 2
            for (k in 0 until 6) {
                if (cursor + 1 >= text.length || text[cursor] != '\u00a7' ||
                    Character.digit(text[cursor + 1], 16) < 0
                ) return 0
                cursor += 2
            }
            return cursor - offset
        }
        return if ("0123456789abcdefklmnor".indexOf(code) >= 0) 2 else 0
    }
}
