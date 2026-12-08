package app.heckit.ide.aihandoff

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Color
import java.time.Duration
import java.time.Instant

/** Farben und Balken für Verbrauch (Kontext, Plan-Limits): grün, ab 60 % gelb, ab 85 % rot. */
object UsageBars {
    private val green = JBColor(0x5A9E6F, 0x6FBF85)
    private val amber = JBColor(0xC98A1A, 0xD9A23A)
    private val red = JBColor(0xC7222D, 0xE55765)

    fun color(pct: Double): Color = when { pct >= 85 -> red; pct >= 60 -> amber; else -> green }

    /**
     * Balken für HTML (Tooltip der Kopfzeile) aus dem Zeichen „▬“ in zwei Farben. Die Tabelle mit td width/bgcolor bis
     * 1.13.0 schrumpfte im Tooltip der IDE (JBHtmlPane) auf einen Strich von 2 px (Screenshot 2026-11-29), in schlichtem
     * Swing-HTML aber nicht - Text dagegen kann nicht schrumpfen und sieht in beiden gleich aus (headless geprüft).
     * Ab 1 % mindestens ein farbiges Stück, damit Verbrauch sichtbar ist. Schrift fest "SansSerif" (logische Java-Schrift,
     * auf jedem System da): Wie dick „▬“ ist, hängt an der Schrift - in einer Serifenschrift nur ein Strich.
     */
    fun html(pct: Double, segments: Int = 15, background: Color? = UIUtil.getToolTipBackground()): String {
        val p = pct.coerceIn(0.0, 100.0)
        val filled = Math.round(segments * p / 100).toInt().let { if (p > 0) it.coerceAtLeast(1) else it }
        // background = null: auf dem Hintergrund von Editor und Panels (Karte im Session-Reiter) statt im Tooltip.
        val track = ColorUtil.toHtmlColor(ColorUtil.mix(background ?: UIUtil.getPanelBackground(), UIUtil.getContextHelpForeground(), 0.4))
        return "<nobr><font face=\"SansSerif\" color=\"${ColorUtil.toHtmlColor(color(pct))}\">" + "▬".repeat(filled) + "</font>" +
            "<font face=\"SansSerif\" color=\"$track\">" + "▬".repeat(segments - filled) + "</font></nobr>"
    }

    /** "in 2 h 10 min" bis zum Zurücksetzen. */
    fun until(at: Instant): String {
        val m = Duration.between(Instant.now(), at).toMinutes().coerceAtLeast(0)
        return when { m < 60 -> "in $m min"; m < 48 * 60 -> "in ${m / 60} h ${m % 60} min"; else -> "in ${m / 1440} days" }
    }

    /** Flacher Balken mit runden Enden in der Farbe des Verbrauchs. */
    class Bar(private val pct: Double) : javax.swing.JComponent() {
        override fun getPreferredSize() = java.awt.Dimension(JBUI.scale(100), JBUI.scale(6))
        override fun paintComponent(g: java.awt.Graphics) {
            val g2 = g.create() as java.awt.Graphics2D
            try {
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                val h = height; val arc = h
                g2.color = ColorUtil.mix(UIUtil.getPanelBackground(), UIUtil.getContextHelpForeground(), 0.25)
                g2.fillRoundRect(0, 0, width, h, arc, arc)
                val w = (width * pct.coerceIn(0.0, 100.0) / 100).toInt()
                if (w > 0) { g2.color = color(pct); g2.fillRoundRect(0, 0, maxOf(w, h), h, arc, arc) }
            } finally { g2.dispose() }
        }
    }
}
