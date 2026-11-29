package app.heckit.ide.aihandoff

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

/**
 * Aus Session-Reitern gesendete Prompts dieses Projekts (neueste zuletzt) für ↑/↓ im Eingabefeld, wie im Terminal von
 * Claude Code. Fürs Projekt statt je Reiter: Auch ein neuer Reiter holt den Prompt zurück, der im alten unterwegs verloren
 * ging (2026-11-29: die Ordner-Freigabe von Claude Code schluckte einen Prompt, er stand nirgends mehr). Nur im Speicher.
 */
@Service(Service.Level.PROJECT)
class PromptHistory {
    private val list = ArrayList<String>()

    fun items(): List<String> = synchronized(list) { list.toList() }

    /** Merken; derselbe Prompt gleich noch einmal zählt nicht doppelt. */
    fun add(text: String) {
        val t = text.trimEnd().takeIf { it.isNotBlank() } ?: return
        synchronized(list) {
            if (list.lastOrNull() == t) return
            list += t
            if (list.size > MAX) list.subList(0, list.size - MAX).clear()
        }
    }

    companion object {
        private const val MAX = 100
        fun getInstance(project: Project): PromptHistory = project.service()
    }
}
