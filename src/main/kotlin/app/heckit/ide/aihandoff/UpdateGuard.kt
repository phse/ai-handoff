package app.heckit.ide.aihandoff

import com.intellij.ide.plugins.DynamicPluginVetoer
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.ProjectManager

/**
 * Kein Neuladen von Handoff (Update, Deaktivieren, Deinstallieren ohne Neustart), solange Session-Reiter offen sind: Beim
 * Neuladen schließt die IDE alle Reiter des Plugins, mitten in der Arbeit an einer Session ("Update all plugins",
 * 2026-12-10). Mit dem Einspruch installiert die IDE das Update erst beim nächsten Start und bietet "Restart IDE" an - man
 * bringt die Session zu Ende und startet selbst neu. Ohne offene Session-Reiter bleibt es beim Neuladen ohne Neustart.
 *
 * Die IDE fragt die Einsprüche der installierten Version (DynamicPlugins.checkCanUnloadWithoutRestart in 261,
 * DynamicPluginsValidators.validatePluginUnloadingIsNotVetoed in 263) - wirkt also erst für Updates, die auf diese Version
 * folgen. Die Erstinstallation entlädt nichts und bleibt ohne Neustart.
 */
class UpdateGuard : DynamicPluginVetoer {
    override fun vetoPluginUnload(pluginDescriptor: IdeaPluginDescriptor): String? {
        if (pluginDescriptor.pluginId.idString != "app.heckit.ide.aihandoff") return null
        // Sandbox: Hot-Reload nach jedem Build soll ohne Neustart gehen (build.gradle.kts, runIde).
        if (System.getProperty("handoff.reloadWithSessions") == "true") return null
        val open = ProjectManager.getInstance().openProjects.sumOf { p ->
            if (p.isDisposed) 0 else FileEditorManager.getInstance(p).openFiles.count { it is SessionFile }
        }
        if (open == 0) return null
        return "Handoff has $open Claude session tab" + (if (open == 1) "" else "s") +
            " open. Restart the IDE when your sessions are done to finish the update."
    }
}
