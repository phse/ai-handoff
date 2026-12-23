package app.heckit.ide.aihandoff

import com.intellij.openapi.Disposable
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import java.awt.AWTEvent
import java.awt.BorderLayout
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.HierarchyEvent
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * Overlay unter der Kopfzeile eines Session-Reiters: Fährt die Maus irgendwo über die Leiste (außer über [exclude], die
 * Icon-Knöpfe mit eigenem Tooltip), erscheint nach kurzer Zeit ein Popup mit echten Swing-Elementen - anklickbar, anders als
 * ein Tooltip. Es bleibt offen, solange die Maus auf der Leiste oder im Popup ist, auch auf dem Weg von der Leiste hinein
 * (2026-12-22: Ordner im Overlay anklickbar, Modell und Effort dort wählbar).
 *
 * Mausbewegungen zentral per AWTEventListener (Kinder mit eigenen Listenern schlucken sonst Enter/Exit, ide-api.md), nur
 * angemeldet, solange die Leiste sichtbar ist. Das Popup nimmt keinen Fokus - das Eingabefeld behält ihn.
 */
class HeaderOverlay(
    private val anchor: JComponent,
    private val exclude: JComponent?,
    parent: Disposable,
    private val build: () -> JComponent?,
) : Disposable {
    // Bei jedem Öffnen neu: Ein einmal angelegtes Panel behielt nach einem Theme-Wechsel seinen alten Hintergrund (außerhalb
    // der Fenster bekommt es kein updateUI) - dunkles Overlay mit dunkler Schrift im hellen Theme (Handtest 73.9, 2026-12-22).
    private var root = newRoot()

    private fun newRoot() = JPanel(BorderLayout()).apply { border = JBUI.Borders.empty(10, 12) }
    private var popup: JBPopup? = null
    private var registered = false
    private val showTimer = Timer(SHOW_MS) { open(null) }.apply { isRepeats = false }
    private val hideTimer = Timer(HIDE_MS) { close() }.apply { isRepeats = false }

    private val listener = AWTEventListener { e ->
        if (e !is MouseEvent) return@AWTEventListener
        when (e.id) {
            MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_ENTERED, MouseEvent.MOUSE_EXITED -> onMove(e)
            // Gedrückte Taste (Text markieren, ziehen): nichts öffnen.
            MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_DRAGGED -> if (!overPopup(e.locationOnScreen)) showTimer.stop()
        }
    }

    init {
        com.intellij.openapi.util.Disposer.register(parent, this)
        anchor.putClientProperty(PROPERTY, this)
        anchor.addHierarchyListener { e ->
            if (e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() == 0L) return@addHierarchyListener
            if (anchor.isShowing) register() else { unregister(); close() }
        }
        if (anchor.isShowing) register()
    }

    val isOpen: Boolean get() = popup?.isVisible == true

    /** Inhalt neu aufbauen, falls offen - an Ort und Stelle, ohne zu schließen (regelmäßige Aktualisierung). */
    fun refresh() {
        val p = popup?.takeIf { it.isVisible } ?: return
        val content = build() ?: return close()
        root.removeAll(); root.add(content, BorderLayout.CENTER)
        root.revalidate(); root.repaint()
        // setSize hält die erste preferredSize sonst fest (ide-api.md, Popup-Größe).
        p.content.preferredSize = null
        p.pack(true, true)
    }

    private fun register() {
        if (registered) return
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)
        registered = true
    }

    private fun unregister() {
        if (!registered) return
        Toolkit.getDefaultToolkit().removeAWTEventListener(listener)
        registered = false
    }

    private fun screenRect(c: JComponent): Rectangle? =
        if (!c.isShowing) null else Rectangle(c.locationOnScreen, c.size)

    private fun overHeader(p: Point): Boolean {
        val r = screenRect(anchor) ?: return false
        // Etwas Luft nach unten: Rahmen von Leiste und Popup sollen beim Hinüberfahren keine Lücke lassen.
        r.height += JBUI.scale(GAP)
        if (!r.contains(p)) return false
        if (exclude?.let { ex -> screenRect(ex)?.contains(p) } == true) return false
        // Nur, wenn unter der Maus wirklich die Leiste (bzw. der Reiter darunter) liegt: Ein verdeckter Session-Reiter
        // (anderer Editor-Reiter aktiv, z. B. PDF) zählte sonst als sichtbar, und das Overlay ging schon beim Überfahren
        // der Editor-Reiter auf (2026-12-23).
        val pane = javax.swing.SwingUtilities.getRootPane(anchor)?.layeredPane ?: return false
        val local = Point(p).also { javax.swing.SwingUtilities.convertPointFromScreen(it, pane) }
        val hit = javax.swing.SwingUtilities.getDeepestComponentAt(pane, local.x, local.y) ?: return false
        return javax.swing.SwingUtilities.isDescendingFrom(hit, anchor.parent ?: anchor)
    }

    private fun overPopup(p: Point): Boolean {
        val c = popup?.takeIf { it.isVisible }?.content ?: return false
        return screenRect(c)?.contains(p) == true
    }

    private fun onMove(e: MouseEvent) {
        val p = e.locationOnScreen
        val buttonDown = e.modifiersEx and (MouseEvent.BUTTON1_DOWN_MASK or MouseEvent.BUTTON2_DOWN_MASK or MouseEvent.BUTTON3_DOWN_MASK) != 0
        val header = overHeader(p)
        if (header || overPopup(p)) {
            hideTimer.stop()
            if (!isOpen && header && !buttonDown && !showTimer.isRunning) showTimer.restart()
        } else {
            showTimer.stop()
            if (isOpen && !hideTimer.isRunning) hideTimer.restart()
        }
    }

    /** Ohne Maus an Stelle [x] der Leiste öffnen - nur für den Screenshot-Helfer. */
    fun openAt(x: Int) = open(x)

    private fun open(forcedX: Int?) {
        if (isOpen || !anchor.isShowing) return
        val local = if (forcedX != null) Point(forcedX, 0) else {
            // Nur, wenn die Maus noch auf der Leiste ist (der Timer lief los, dann ging sie weg ohne weitere Bewegung).
            val mouse = java.awt.MouseInfo.getPointerInfo()?.location ?: return
            if (!overHeader(mouse)) return
            // Ein anderes Popup (Vervollständigung, Menü) ist offen: nicht darüberlegen.
            if (JBPopupFactory.getInstance().isPopupActive) return
            Point(mouse).also { SwingUtilities.convertPointFromScreen(it, anchor) }
        }
        val content = build() ?: return
        root = newRoot().apply { add(content, BorderLayout.CENTER) }
        val p = JBPopupFactory.getInstance().createComponentPopupBuilder(root, null)
            .setRequestFocus(false)
            .setFocusable(false)
            .setCancelOnClickOutside(true)
            .setCancelOnWindowDeactivation(true)
            .setCancelOnOtherWindowOpen(true)
            .setMovable(false)
            .setResizable(false)
            .setShowBorder(true)
            .createPopup()
        popup = p
        // Bündig unter der Leiste, links an der Stelle, wo die Maus hineinkam - danach bleibt es stehen.
        val width = root.preferredSize.width
        val x = (local.x - JBUI.scale(24)).coerceAtMost(anchor.width - width - JBUI.scale(8)).coerceAtLeast(0)
        p.show(RelativePoint(anchor, Point(x, anchor.height)))
    }

    fun close() {
        showTimer.stop(); hideTimer.stop()
        popup?.takeIf { !it.isDisposed }?.cancel()
        popup = null
    }

    override fun dispose() {
        unregister()
        close()
    }

    companion object {
        /** Client-Property der Leiste mit ihrem Overlay (Screenshot-Helfer). */
        const val PROPERTY = "handoff.headerOverlay"
        private const val SHOW_MS = 350
        private const val HIDE_MS = 300
        private const val GAP = 4
    }
}

/**
 * Wählbarer Wert im Overlay (Modell, Effort) als runde Marke - selbst gezeichnet, Werkzeugleisten-Knöpfe sind im dunklen Theme
 * kaum als Knöpfe zu erkennen (ui-gestaltung.md). Aktiv: gefüllt in der Akzentfarbe, fett. [emphasis]: nur Anzeige (Effort im Kopf).
 */
class OverlayChip(
    text: String,
    private val selected: Boolean,
    private val enabled: Boolean,
    private val emphasis: Boolean = false,
    tooltip: String? = null,
    private val onClick: (() -> Unit)? = null,
) : com.intellij.ui.components.JBLabel(text) {
    private var hover = false

    init {
        border = JBUI.Borders.empty(2, 8)
        toolTipText = tooltip
        if (selected) font = font.deriveFont(java.awt.Font.BOLD)
        foreground = when {
            selected -> ACCENT_TEXT
            !enabled -> com.intellij.util.ui.UIUtil.getContextHelpForeground()
            else -> com.intellij.util.ui.UIUtil.getLabelForeground()
        }
        if (onClick != null && enabled && !selected) {
            cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
            addMouseListener(object : java.awt.event.MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) { hover = true; repaint() }
                override fun mouseExited(e: MouseEvent) { hover = false; repaint() }
                override fun mouseClicked(e: MouseEvent) { onClick.invoke() }
            })
        }
    }

    override fun paintComponent(g: java.awt.Graphics) {
        val g2 = g.create() as java.awt.Graphics2D
        try {
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = height.toFloat()
            val r = java.awt.geom.RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, arc, arc)
            when {
                selected -> { g2.color = if (emphasis) ACCENT_SOFT else ACCENT; g2.fill(r) }
                hover -> { g2.color = JBUI.CurrentTheme.ActionButton.hoverBackground(); g2.fill(r); g2.color = com.intellij.ui.JBColor.border(); g2.draw(r) }
                else -> { g2.color = com.intellij.ui.JBColor.border(); g2.draw(r) }
            }
        } finally { g2.dispose() }
        super.paintComponent(g)
    }

    private companion object {
        val ACCENT = com.intellij.ui.JBColor(0x3574F0, 0x3574F0)
        val ACCENT_SOFT = com.intellij.ui.JBColor(0x2E5FC4, 0x2E5FC4)
        val ACCENT_TEXT = com.intellij.ui.JBColor(0xFFFFFF, 0xFFFFFF)
    }
}
