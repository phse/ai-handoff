package app.heckit.ide.aihandoff

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.Disposable
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.StringWriter
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.TransferHandler
import javax.swing.text.AttributeSet
import javax.swing.text.Element
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLDocument

/**
 * Markierten Text im Session-Reiter als Markdown kopieren statt als dargestellten Text: Fett, Code, Überschriften und vor
 * allem die Nummern der Listen gingen verloren (die zeichnet nur die Ansicht, 2026-12-10). Als Text geht Markdown mit, als
 * HTML die markierte Stelle - Mail, Slack & Co. fügen dann weiter formatiert ein.
 *
 * ⌘C erreicht den TransferHandler nicht: Die IDE-Aktion $Copy kopiert bei Swing-Textfeldern selbst den markierten Text
 * (CopyAction → EditorCopyPasteHelper, nachgelesen in 261). Deshalb zusätzlich das Kürzel direkt am Feld.
 */
object MarkdownCopy {
    /** [skipHref]: Links, deren Text nicht mitgehen soll (z. B. "⧉ Copy"). */
    fun install(pane: JEditorPane, parent: Disposable, skipHref: (String) -> Boolean) {
        pane.transferHandler = Handler(skipHref)
        object : DumbAwareAction() {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = pane.selectionStart != pane.selectionEnd }
            override fun actionPerformed(e: AnActionEvent) {
                transferable(pane, skipHref)?.let { CopyPasteManager.getInstance().setContents(it) }
            }
        }.registerCustomShortcutSet(CommonShortcuts.getCopy(), pane, parent)
    }

    private class Handler(private val skipHref: (String) -> Boolean) : TransferHandler() {
        override fun getSourceActions(c: JComponent) = COPY
        override fun createTransferable(c: JComponent): Transferable? = (c as? JEditorPane)?.let { transferable(it, skipHref) }
    }

    fun transferable(pane: JEditorPane, skipHref: (String) -> Boolean): Transferable? {
        val start = minOf(pane.selectionStart, pane.selectionEnd)
        val end = maxOf(pane.selectionStart, pane.selectionEnd)
        if (start == end) return null
        val doc = pane.document as? HTMLDocument ?: return null
        // Geschützte Leerzeichen (Einrückung von Prompts wird als &nbsp; gezeigt) als normale kopieren - im Editor standen
        // sonst lauter NBSP-Zeichen statt Einrückung (Nutzer 2026-12-22). Das HTML behält sie, dort halten sie die Einrückung.
        val md = (runCatching { markdown(doc, start, end, skipHref) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: pane.selectedText ?: return null).replace('\u00a0', ' ')
        val html = runCatching { StringWriter().also { pane.editorKit.write(it, doc, start, end - start) }.toString() }.getOrNull()
        return MdTransferable(md, html)
    }

    private class MdTransferable(private val text: String, private val html: String?) : Transferable {
        private val htmlFlavor = DataFlavor("text/html;class=java.lang.String")
        override fun getTransferDataFlavors(): Array<DataFlavor> =
            if (html != null) arrayOf(DataFlavor.stringFlavor, htmlFlavor) else arrayOf(DataFlavor.stringFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = transferDataFlavors.any { it.equals(flavor) }
        override fun getTransferData(flavor: DataFlavor): Any = when {
            flavor.equals(DataFlavor.stringFlavor) -> text
            html != null && flavor.equals(htmlFlavor) -> html
            else -> throw UnsupportedFlavorException(flavor)
        }
    }

    /** Markdown für den Bereich [start, end) des Dokuments. */
    fun markdown(doc: HTMLDocument, start: Int, end: Int, skipHref: (String) -> Boolean = { false }): String {
        val out = StringBuilder()
        block(doc.defaultRootElement, doc, start, end, skipHref, out, ListCtx(null, 0))
        // Zeilenende eines Absatzes kommt als Leerzeichen an - am Zeilenende weglassen.
        return out.toString().replace(Regex(" +\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim('\n') + "\n"
    }

    private class ListCtx(val ordered: Boolean?, val depth: Int, var number: Int = 1)

    private fun tag(e: Element): HTML.Tag? = e.attributes.getAttribute(javax.swing.text.StyleConstants.NameAttribute) as? HTML.Tag

    private fun overlaps(e: Element, start: Int, end: Int) = e.endOffset > start && e.startOffset < end

    private fun block(e: Element, doc: HTMLDocument, start: Int, end: Int, skip: (String) -> Boolean, out: StringBuilder, list: ListCtx) {
        val t = tag(e)
        when {
            t == HTML.Tag.OL || t == HTML.Tag.UL -> {
                val first = (e.attributes.getAttribute(HTML.Attribute.START) as? String)?.toIntOrNull() ?: 1
                val ctx = ListCtx(t == HTML.Tag.OL, if (list.ordered == null) 0 else list.depth + 1, first)
                for (i in 0 until e.elementCount) {
                    val c = e.getElement(i)
                    if (tag(c) == HTML.Tag.LI) {
                        if (overlaps(c, start, end)) block(c, doc, start, end, skip, out, ctx)
                        ctx.number++
                    } else if (overlaps(c, start, end)) block(c, doc, start, end, skip, out, ctx)
                }
                if (ctx.depth == 0) out.append('\n')
            }
            t == HTML.Tag.LI -> {
                if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                out.append("   ".repeat(list.depth)).append(if (list.ordered == true) "${list.number}. " else "- ")
                val before = out.length
                for (i in 0 until e.elementCount) {
                    val c = e.getElement(i)
                    if (!overlaps(c, start, end)) continue
                    // Eingebettete Unterliste in eigener Zeile; der Text des Punkts steht in einem impliziten Absatz.
                    if (tag(c) == HTML.Tag.OL || tag(c) == HTML.Tag.UL) block(c, doc, start, end, skip, out, list)
                    else { inline(c, doc, start, end, skip, out); }
                }
                if (out.length == before) out.setLength(before) // leerer Punkt
                if (!out.endsWith("\n")) out.append('\n')
            }
            t == HTML.Tag.PRE -> {
                out.append("\n```\n").append(text(doc, e, start, end).trimEnd('\n')).append("\n```\n\n")
            }
            t in HEADINGS -> {
                out.append("\n").append("#".repeat(HEADINGS.indexOf(t) + 1)).append(' ')
                inline(e, doc, start, end, skip, out)
                out.append("\n\n")
            }
            // Nur echte Tabellen (Markdown-Tabellen haben eine Kopfzeile mit <th>) als Tabelle; Layout-Tabellen wie die Zeile mit
            // Prompt und Uhrzeit als Absätze.
            t == HTML.Tag.TR && hasHeader(e.parentElement) -> {
                val cells = (0 until e.elementCount).map { e.getElement(it) }.filter { overlaps(it, start, end) }
                val texts = cells.map { c -> StringBuilder().also { inline(c, doc, start, end, skip, it) }.toString().replace("\n", " ").trim() }
                out.append("| ").append(texts.joinToString(" | ")).append(" |\n")
                if (cells.all { tag(it) == HTML.Tag.TH }) out.append("|").append(cells.joinToString("|") { " --- " }).append("|\n")
            }
            t == HTML.Tag.P || t == HTML.Tag.IMPLIED || (e.isLeaf.not() && isParagraph(e)) -> {
                val sb = StringBuilder()
                inline(e, doc, start, end, skip, sb)
                if (sb.isNotBlank()) out.append(sb.toString().trim()).append(if (list.ordered == null) "\n\n" else "\n")
            }
            else -> for (i in 0 until e.elementCount) {
                val c = e.getElement(i)
                if (overlaps(c, start, end)) block(c, doc, start, end, skip, out, list)
            }
        }
    }

    private fun hasHeader(table: Element?): Boolean {
        val first = table?.takeIf { it.elementCount > 0 }?.getElement(0) ?: return false
        return first.elementCount > 0 && (0 until first.elementCount).all { tag(first.getElement(it)) == HTML.Tag.TH }
    }

    private val HEADINGS = listOf(HTML.Tag.H1, HTML.Tag.H2, HTML.Tag.H3, HTML.Tag.H4, HTML.Tag.H5, HTML.Tag.H6)

    /** Absatz = Element, dessen Kinder Blätter (Text) sind. */
    private fun isParagraph(e: Element) = e.elementCount > 0 && (0 until e.elementCount).all { e.getElement(it).isLeaf }

    private fun text(doc: HTMLDocument, e: Element, start: Int, end: Int): String {
        val s = maxOf(start, e.startOffset); val t = minOf(end, e.endOffset)
        return if (t > s) doc.getText(s, t - s) else ""
    }

    /** Text der Blätter unter [e] mit Fett/Kursiv/Code/Links; gleiche Auszeichnung nebeneinander wird zusammengefasst. */
    private fun inline(e: Element, doc: HTMLDocument, start: Int, end: Int, skip: (String) -> Boolean, out: StringBuilder) {
        data class Style(val bold: Boolean, val italic: Boolean, val code: Boolean, val href: String?)
        val runs = mutableListOf<Pair<Style, StringBuilder>>()
        fun leaves(el: Element) {
            if (!overlaps(el, start, end) && el.startOffset != el.endOffset) return
            if (!el.isLeaf) { for (i in 0 until el.elementCount) leaves(el.getElement(i)); return }
            val a = el.attributes
            val href = (a.getAttribute(HTML.Tag.A) as? AttributeSet)?.getAttribute(HTML.Attribute.HREF) as? String
            if (href != null && skip(href)) return
            if (tag(el) == HTML.Tag.BR) { runs.lastOrNull()?.second?.append('\n'); return }
            val s = text(doc, el, start, end).replace("\n", if (tag(e) == HTML.Tag.PRE) "\n" else " ")
            if (s.isEmpty()) return
            val style = Style(a.isDefined(HTML.Tag.B) || a.isDefined(HTML.Tag.STRONG), a.isDefined(HTML.Tag.I) || a.isDefined(HTML.Tag.EM),
                a.isDefined(HTML.Tag.CODE), href)
            if (runs.isNotEmpty() && runs.last().first == style) runs.last().second.append(s) else runs += style to StringBuilder(s)
        }
        leaves(e)
        for ((st, sb) in runs) {
            val raw = sb.toString()
            // Leerzeichen außerhalb der Auszeichnung lassen - "** fett**" wäre kein Fett.
            val lead = raw.takeWhile { it == ' ' }; val trail = raw.drop(lead.length).takeLastWhile { it == ' ' }
            var s = raw.trim(' ')
            if (s.isEmpty()) { out.append(raw); continue }
            if (st.code) s = "`$s`"
            if (st.italic) s = "*$s*"
            if (st.bold) s = "**$s**"
            // Interne Links der Ansicht (handoff-…: Befehl ausführen, Prompt …) und Sprungmarken nur als Text.
            if (st.href != null && !st.href.startsWith("#") && !st.href.startsWith("handoff")) s = "[$s](${st.href})"
            out.append(lead).append(s).append(trail)
        }
    }
}
