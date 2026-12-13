package app.heckit.ide.aihandoff

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.io.File
import java.time.Instant

/**
 * Experimentell (2026-12-09): Karten per Remote Control beantworten. Vom Handy aus sieht man die Karten der IDE nicht.
 * Ist Remote Control an, sagt handoff_wait_for_result Claude, die Karte als Text in den Chat zu schreiben; die Antwort
 * des Nutzers kommt als Nachricht (auch mitten in der Arbeit, als eingereihter Prompt) und Claude reicht sie per
 * handoff_answer_remote weiter. Damit Claude sich nicht selbst freigibt, muss der Text nach dem Anlegen der Karte als
 * Nachricht des Nutzers im Protokoll stehen.
 */
object RemoteCards {
    /** Karten, zu denen Claude den Hinweis schon bekommen hat - danach nur noch kurz. */
    private val hinted = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private val YES = Regex("^(ja|j|jo|jep|yes|y|ok|okay|go|los|run|ausführen|mach|mach das|passt|gut|freigabe|freigegeben|approve|approved|lgtm|👍)\\b[.!]?", RegexOption.IGNORE_CASE)
    private val NO = Regex("^(nein|no|n|nö|stop|stopp|abbrechen|cancel|nicht|lass|lass das|dismiss|👎)\\b", RegexOption.IGNORE_CASE)

    fun isRemote(transcript: String?) = transcript != null && TranscriptMeta.of(transcript).remote

    /** Zusatz für "pending", solange Remote Control an ist. */
    fun hint(p: Proposal): String {
        if (p.secret != null) return "\nRemote Control is on: secrets cannot be entered remotely - tell the user it waits in the IDE."
        if (p.askSession != null) return ""
        if (!hinted.add(p.id)) return "\nRemote Control is on: if the user answers in chat, pass the reply on with handoff_answer_remote(id=\"${p.id}\", reply=...)."
        return """
            |
            |Remote Control is on - the user may be on their phone and cannot see this card. Post it in the chat now, as text:
            |${describe(p).prependIndent("  ")}
            |Tell them how to answer (${howTo(p)}). Their reply reaches you as a message (while you keep waiting, or as the next
            |prompt if you end your turn); pass it on verbatim with handoff_answer_remote(id="${p.id}", reply=<their words>),
            |then call handoff_wait_for_result again.
            |Never answer for the user: the reply must be their own message.
            """.trimMargin()
    }

    private fun howTo(p: Proposal) = when {
        p.review -> "\"ok\" approves, anything else goes back as change requests"
        p.isAsk -> "option numbers like \"2\" or \"1,3\", or own words"
        p.isChecklist -> "a short report, e.g. \"all ok\" or \"3 fails: ...\""
        p.images.size > 1 -> "the image number, \"ok\" for all, or \"no\" with a note"
        else -> "\"ja\"/\"ok\" runs it in the IDE, \"nein\" dismisses it"
    }

    private fun describe(p: Proposal): String = when {
        p.review -> "Review requested: ${p.reason}"
        p.isAsk -> p.questions.mapIndexed { qi, q ->
            (if (p.questions.size > 1) "Question ${qi + 1}: " else "") + q.question + "\n" +
                q.options.mapIndexed { i, o -> "${i + 1}. ${o.label}" + o.description.takeIf { it.isNotBlank() }?.let { " - $it" }.orEmpty() }.joinToString("\n")
        }.joinToString("\n\n")
        p.isChecklist -> p.reason + "\n" + p.checks.mapIndexed { i, c -> "${i + 1}. ${c.step}" + c.expected.takeIf { it.isNotBlank() }?.let { " → $it" }.orEmpty() }.joinToString("\n")
        p.steps.isNotEmpty() -> p.reason + "\n" + p.steps.mapIndexed { i, s -> "${i + 1}. ${s.command}" }.joinToString("\n")
        p.images.isNotEmpty() -> p.reason + "\n" + p.images.mapIndexed { i, f -> "${i + 1}. $f" }.joinToString("\n")
        else -> p.reason + "\n" + p.command + (if (p.risky) "\n(marked risky)" else "")
    }

    /** Antwort vom Handy auf die Karte anwenden; Rückgabe für Claude. */
    fun answer(project: Project, p: Proposal, reply: String, transcript: String?): String {
        val text = reply.trim()
        if (!p.isPending) return "Card ${p.id} is no longer open (${p.state.name.lowercase()}); call handoff_wait_for_result to get its result."
        if (p.secret != null) return "Secrets cannot be answered remotely; the user has to enter it in the IDE."
        if (p.askSession != null) return "This question came from AskUserQuestion; the user answers it in the terminal."
        if (text.isEmpty()) return "Empty reply."
        if (transcript == null) return "Not answered: your session could not be identified (no hook call found). Ask the user to answer in the IDE."
        if (!isRemote(transcript)) return "Not answered: Remote Control is not on for your session - the user answers in the IDE."
        if (!userSaid(transcript, p.createdAt, text)) return "Not answered: \"${text.take(80)}\" is not in a message from the user sent after " +
            "the card appeared. Pass on the user's own words verbatim; never answer for them."
        val service = HandoffService.getInstance(project)
        val yes = YES.containsMatchIn(text)
        val no = !yes && NO.containsMatchIn(text)
        fun later(r: () -> Unit) = ApplicationManager.getApplication().invokeLater(r, project.disposed)
        when {
            p.review -> later { service.finishReview(p, if (yes && text.length < 30) null else text) }
            p.isAsk -> {
                val numbers = Regex("\\d+").findAll(text).map { it.value.toInt() - 1 }.toList()
                val q = p.questions.first()
                if (p.questions.size == 1 && text.matches(Regex("[\\d\\s,;.und&+]+")) && numbers.isNotEmpty() && numbers.all { it in q.options.indices }) {
                    q.picked.clear(); q.picked += if (q.multiSelect) numbers else numbers.take(1)
                } else q.own = text
                later { service.answer(p) }
            }
            p.isChecklist -> { p.note = "(answered remotely) $text"; later { service.answer(p) } }
            p.images.isNotEmpty() -> {
                val n = Regex("^\\d+").find(text)?.value?.toInt()?.minus(1)
                when {
                    n != null && n in p.images.indices -> later { service.choose(p, n, text.takeIf { it.length > 3 }) }
                    yes -> later { service.choose(p, if (p.images.size == 1) 0 else Proposal.ALL, null) }
                    else -> later { service.dismiss(p, text) }
                }
            }
            // Befehle: nur bei klarem Ja oder Nein - sonst lieber nachfragen als etwas ausführen.
            yes -> later { CommandRunner.run(project, p) }
            no -> later { service.dismiss(p, text) }
            else -> return "Not answered: \"${text.take(80)}\" is neither a clear yes nor no. Ask the user again (\"ja\" runs it, \"nein\" dismisses it)."
        }
        return "Passed on to card ${p.id}. Call handoff_wait_for_result(id=\"${p.id}\") for the result."
    }

    /** Steht [reply] in einer Nachricht des Nutzers (Prompt oder eingereihter Prompt) seit [since]? */
    private fun userSaid(transcript: String, since: Long, reply: String): Boolean {
        fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim().lowercase()
        val want = norm(reply)
        return runCatching {
            File(transcript).useLines { lines ->
                lines.toList().takeLast(400).any { line ->
                    if (!line.contains("\"user\"") && !line.contains("queued_command")) return@any false
                    val o = runCatching { JsonParser.parseString(line).asJsonObject }.getOrNull() ?: return@any false
                    val time = o.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asString?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return@any false
                    if (time < since - 2000) return@any false
                    val text = when (o.get("type")?.asString) {
                        "user" -> if (o.get("isMeta")?.asBoolean == true) null else texts(o.getAsJsonObject("message")?.get("content"))
                        "attachment" -> o.getAsJsonObject("attachment")?.takeIf { it.get("type")?.asString == "queued_command" }?.get("prompt")?.let { texts(it) }
                        else -> null
                    } ?: return@any false
                    norm(text).contains(want)
                }
            }
        }.getOrDefault(false)
    }

    /** Text einer Nachricht ohne Werkzeug-Ergebnisse. */
    private fun texts(e: JsonElement?): String? = when {
        e == null || e.isJsonNull -> null
        e.isJsonPrimitive -> e.asString
        e.isJsonArray -> e.asJsonArray.mapNotNull { it.takeIf { it.isJsonObject }?.asJsonObject?.takeIf { o -> o.get("type")?.asString == "text" }?.get("text")?.asString }
            .joinToString("\n").takeIf { it.isNotEmpty() }
        else -> null
    }
}
