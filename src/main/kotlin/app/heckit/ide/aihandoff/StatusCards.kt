package app.heckit.ide.aihandoff

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.ColorUtil
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * `/usage` und `/status` öffnen in Claude Code einen Dialog im Terminal und schreiben nichts ins Protokoll. Der Session-Reiter
 * zeigt stattdessen eine Karte aus den Statuszeilen-Daten (`statusline.json`, je Session gemerkt). Was die Datei nicht kennt
 * (Wochenlimits je Modell, Zusatzkontingent, Konto, MCP-Server), bleibt dem Dialog im Terminal vorbehalten.
 */
object StatusCards {
    /** Befehle, für die es eine Karte gibt (ohne Argumente). */
    fun handles(text: String): String? = text.trim().lowercase().removePrefix("/").takeIf { text.trim().startsWith("/") && it in setOf("usage", "status") }

    /** Inhalt der Karte als Swing-HTML; [status] = letzter Inhalt von statusline.json für diese Session (oder null). */
    fun html(cmd: String, status: JsonObject?, linkOf: (String) -> String): String = when (cmd) {
        "usage" -> usage(status)
        else -> status(status, linkOf)
    }

    private val time = DateTimeFormatter.ofPattern("EEE HH:mm").withZone(ZoneId.systemDefault())
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

    private fun usage(s: JsonObject?): String = buildString {
        val rows = mutableListOf<String>()
        if (!PlanLimits.isInstalled()) rows += row("Plan limits", "", "Not set up - <b>Show Plan Limits…</b> in the Handoff tool window's <b>Usage</b> tab")
        else {
            val l = PlanLimits.read()
            fun limit(label: String, w: PlanLimits.Window?) {
                if (w == null) return
                rows += row(label, UsageBars.html(w.usedPercent, background = null), pct(w.usedPercent) +
                    (w.resetsAt?.let { " · resets ${time.format(it)} (${UsageBars.until(it)})" } ?: ""))
            }
            limit("5-hour", l?.fiveHour)
            limit("Weekly", l?.sevenDay)
            if (l?.fiveHour == null && l?.sevenDay == null) rows += row("Plan limits", "", "Not known yet - they come with Claude Code's next reply")
        }
        context(s) { bar, text -> rows += row("Context", bar, text) }
        if (s != null) {
            val cost = s.num("cost", "total_cost_usd")
            val wall = s.num("cost", "total_duration_ms")?.toLong()
            val api = s.num("cost", "total_api_duration_ms")?.toLong()
            val added = s.num("cost", "total_lines_added")?.toLong()
            val removed = s.num("cost", "total_lines_removed")?.toLong()
            // Bei einem Abo zahlt man nicht nach Tokens - Claude Code rechnet trotzdem den Betrag zu API-Preisen aus.
            cost?.let { rows += row("Cost", "", "$%.2f <font color=\"${grey()}\">at API prices</font>".format(java.util.Locale.ROOT, it)) }
            if (wall != null || api != null) rows += row("Time", "", listOfNotNull(wall?.let { duration(it) + " session" }, api?.let { duration(it) + " API" }).joinToString(" · "))
            if (added != null || removed != null) rows += row("Lines", "", "+${added ?: 0} / −${removed ?: 0}")
            s.obj("prompt_cache")?.let { c ->
                val warm = c.bool("warm")
                val expires = c.num("expires_at")?.toLong()?.let { if (it > 100_000_000_000L) Instant.ofEpochMilli(it) else Instant.ofEpochSecond(it) }
                val ratio = c.num("hit_ratio")
                val ttl = c.str("ttl")
                val state = when {
                    expires != null && expires.isBefore(Instant.now()) -> "<b>cold</b> since ${clock.format(expires)} - the next prompt rebuilds it"
                    expires != null -> "warm until ${clock.format(expires)} (${UsageBars.until(expires)})"
                    warm == true -> "warm"
                    warm == false -> "<b>cold</b>"
                    else -> null
                }
                val text = listOfNotNull(state, ratio?.let { "${Math.round(it * 100)} % hits" }, ttl?.let { "TTL $it" }).joinToString(" · ")
                if (text.isNotEmpty()) rows += row("Prompt cache", "", text)
            }
        }
        table(rows)
        append("<p class=\"note\">Per-model weekly limits and extra usage only show in Claude Code's own /usage.</p>")
        if (s == null) append(noData())
    }

    private fun status(s: JsonObject?, linkOf: (String) -> String): String = buildString {
        if (s == null) { append(noData()); return@buildString }
        val rows = mutableListOf<String>()
        fun esc(v: String?) = v?.let { StringUtil.escapeXmlEntities(it) }
        // Nur Name | Wert: eine Balken-Spalte nur für den Kontext rückte alle Werte weit nach rechts (headless geprüft).
        fun add(name: String, v: String?) { if (!v.isNullOrBlank()) rows += "<tr><td><nobr>$name</nobr></td><td>$v</td></tr>" }
        add("Claude Code", esc(s.str("version")))
        add("Session", listOfNotNull(esc(s.str("session_name"))?.let { "<b>$it</b>" }, esc(s.str("session_id"))).joinToString(" · "))
        add("Model", esc(s.str("model", "display_name"))?.let { m -> m + (s.str("model", "id")?.let { " <font color=\"${grey()}\">${esc(it)}</font>" } ?: "") })
        add("Effort", esc(s.str("effort", "level")))
        add("Thinking", s.bool("thinking", "enabled")?.let { if (it) "on" else "off" })
        add("Fast mode", s.bool("fast_mode")?.let { if (it) "on" else "off" })
        add("Output style", esc(s.str("output_style", "name")))
        context(s) { bar, text -> add("Context", "$bar $text") }
        add("Working directory", (s.str("workspace", "current_dir") ?: s.str("cwd"))?.let(linkOf))
        s.str("workspace", "project_dir")?.takeIf { it != (s.str("workspace", "current_dir") ?: s.str("cwd")) }?.let { add("Project", linkOf(it)) }
        s.obj("workspace")?.get("added_dirs")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }
            ?.takeIf { it.isNotEmpty() }?.let { dirs -> add("Added directories", dirs.joinToString("<br>") { linkOf(it) }) }
        add("Transcript", s.str("transcript_path")?.let(linkOf))
        table(rows)
        append("<p class=\"note\">Account, MCP servers and memory files only show in Claude Code's own /status.</p>")
    }

    private fun context(s: JsonObject?, out: (bar: String, text: String) -> Unit) {
        val pct = s?.num("context_window", "used_percentage") ?: return
        val used = s.num("context_window", "total_input_tokens")?.toLong()
        val size = s.num("context_window", "context_window_size")?.toLong()
        fun k(n: Long) = if (n >= 1_000_000 && n % 1_000_000 == 0L) "${n / 1_000_000}M" else "${(n + 500) / 1000}k"
        out(UsageBars.html(pct, background = null), pct(pct) + (if (used != null && size != null) " · ${k(used)} of ${k(size)} tokens" else ""))
    }

    private fun noData() = "<p class=\"note\">No status line data for this session yet - it comes with Claude Code's next reply" +
        (if (PlanLimits.isInstalled()) "" else " once the status line is set up (<b>Show Plan Limits…</b> in the Handoff tool window's <b>Usage</b> tab)") + ".</p>"

    private fun StringBuilder.table(rows: List<String>) {
        if (rows.isNotEmpty()) append(rows.joinToString("", "<table cellspacing=\"0\" cellpadding=\"2\">", "</table>"))
    }

    private fun row(name: String, bar: String, text: String) =
        "<tr><td><nobr>$name</nobr></td><td valign=\"middle\">$bar</td><td>$text</td></tr>"

    private fun pct(p: Double) = "<b><font color=\"${ColorUtil.toHtmlColor(UsageBars.color(p))}\">${p.toInt()} %</font></b>"

    private fun grey() = ColorUtil.toHtmlColor(com.intellij.util.ui.UIUtil.getContextHelpForeground())

    private fun duration(ms: Long): String {
        val m = ms / 60_000
        return when { m < 1 -> "${ms / 1000} s"; m < 60 -> "$m min"; m < 48 * 60 -> "${m / 60} h ${m % 60} min"; else -> "${m / 1440} days ${m % 1440 / 60} h" }
    }

    private fun JsonObject.at(vararg path: String): JsonElement? {
        var e: JsonElement? = this
        for (k in path) e = e?.takeIf { it.isJsonObject }?.asJsonObject?.get(k)
        return e?.takeIf { !it.isJsonNull }
    }
    private fun JsonObject.str(vararg path: String) = at(*path)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.num(vararg path: String) = at(*path)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
    private fun JsonObject.bool(vararg path: String) = at(*path)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
    private fun JsonObject.obj(vararg path: String) = at(*path)?.takeIf { it.isJsonObject }?.asJsonObject

    /** Pfad als Link im Reiter (Klick öffnet bzw. zeigt ihn); den Text kürzt [shown]. */
    fun fileLink(path: String, shown: String = path.replace(System.getProperty("user.home"), "~")): String =
        if (File(path).exists()) "<a href=\"${StringUtil.escapeXmlEntities(path)}\">${StringUtil.escapeXmlEntities(shown)}</a>" else StringUtil.escapeXmlEntities(shown)
}
