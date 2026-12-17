package app.heckit.ide.aihandoff

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Component
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BoxLayout
import javax.swing.JPanel
import javax.swing.JSeparator
import javax.swing.SwingConstants

/**
 * „React“ unter der letzten Antwort: kleines Fenster mit 5 festen Emojis, den 3 zuletzt benutzten anderen und einer
 * aufklappbaren Liste weiterer (Nutzer 2026-12-17). Das gewählte Emoji geht als Prompt an Claude.
 */
object ReactionPopup {
    val STANDARD = listOf("👍", "👎", "❤️", "❓", "🤷")
    private val MORE = listOf(
        "😀", "😂", "😊", "😍", "🤔", "😅", "😬", "😮", "😢", "😡",
        "🙏", "👏", "🙌", "💪", "👌", "✌️", "🤝", "👀", "🎉", "🔥",
        "✅", "❌", "⚠️", "💡", "🚀", "⭐", "💯", "🐛", "🤯", "😴",
    )
    private const val RECENT_KEY = "app.heckit.ide.aihandoff.recentReactions"

    fun recent(): List<String> =
        PropertiesComponent.getInstance().getList(RECENT_KEY).orEmpty().filter { it !in STANDARD }.take(3)

    private fun remember(emoji: String) {
        if (emoji in STANDARD) return
        val list = (listOf(emoji) + PropertiesComponent.getInstance().getList(RECENT_KEY).orEmpty().filter { it != emoji }).take(3)
        PropertiesComponent.getInstance().setList(RECENT_KEY, list)
    }

    fun show(owner: Component, at: Point, expanded: Boolean = false, onPick: (String) -> Unit) {
        var popup: JBPopup? = null
        fun pick(e: String) { popup?.cancel(); remember(e); onPick(e) }

        val grid = JPanel(GridLayout(0, 10, 0, 0)).apply { isOpaque = false; isVisible = expanded; MORE.forEach { add(button(it, null) { pick(it) }) } }
        val row = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            STANDARD.forEach { add(button(it, null) { pick(it) }) }
            val recent = recent()
            if (recent.isNotEmpty()) {
                add(JSeparator(SwingConstants.VERTICAL).apply { preferredSize = JBUI.size(1, 22) })
                recent.forEach { add(button(it, "Recently used") { pick(it) }) }
            }
            add(JSeparator(SwingConstants.VERTICAL).apply { preferredSize = JBUI.size(1, 22) })
            lateinit var toggle: JBLabel
            // Aufklappen per neuem Fenster: pack() vergrößerte das Fenster nicht, die Liste zeigte nur "..." (Handtest 69).
            toggle = button(if (expanded) "▴" else "▾", if (expanded) "Fewer emojis" else "More emojis") {
                popup?.cancel(); show(owner, at, !expanded, onPick)
            }.apply { font = UIUtil.getLabelFont() }
            add(toggle)
        }
        val panel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(4)
            row.alignmentX = 0f; grid.alignmentX = 0f
            add(row); add(grid)
        }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, null)
            .setRequestFocus(true).setCancelOnClickOutside(true).setCancelKeyEnabled(true).createPopup()
        popup.show(RelativePoint(owner, at))
    }

    private fun button(text: String, tip: String?, action: () -> Unit) = JBLabel(text, SwingConstants.CENTER).apply {
        font = font.deriveFont(font.size2D * 1.5f)
        border = JBUI.Borders.empty(3, 5)
        toolTipText = tip
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        val hover = JBUI.CurrentTheme.ActionButton.hoverBackground()
        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) { isOpaque = true; background = hover; repaint() }
            override fun mouseExited(e: MouseEvent) { isOpaque = false; repaint() }
            override fun mouseClicked(e: MouseEvent) { action() }
        })
    }
}
