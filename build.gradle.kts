import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import java.util.Properties

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.20"
    // Parameter von handoff_ask sind Objekte: Der MCP-Server der IDE leitet ihr Schema aus kotlinx.serialization ab.
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

// Rechnerspezifische Einstellungen (nicht eingecheckt), z. B. platformLocalPath=/Applications/PhpStorm.app
val localProperties = Properties().apply {
    file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}
val platformLocalPath: String? = localProperties.getProperty("platformLocalPath")?.takeIf { file(it).exists() }

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

kotlin {
    jvmToolchain(25)
    compilerOptions { jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY) }
}

// ./gradlew runIde -Pscreenshots=<ordner> baut den Screenshot-Helfer mit ein (nie für Releases verwenden).
val screenshotDir = providers.gradleProperty("screenshots").orNull

sourceSets {
    main {
        if (screenshotDir != null) kotlin.srcDir("src/screenshot/kotlin")
    }
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        if (platformLocalPath != null) {
            local(platformLocalPath)
        } else {
            create(IntelliJPlatformType.PhpStorm, providers.gradleProperty("platformVersion").get())
        }
        // MCP-Server der IDE: Über ihn bekommt Claude Code die Handoff-Werkzeuge.
        bundledPlugin("com.intellij.mcpServer")
        // ShowDiffAction (Diff der Aufgaben-Changelist) liegt im Modul der VCS-Implementierung.
        bundledModule("intellij.platform.vcs.impl")
        // Claude-Sessions im Terminal der IDE starten und ihnen Eingaben schicken (neues Terminal, Modul frontend).
        bundledPlugin("org.jetbrains.plugins.terminal")
        bundledModule("intellij.terminal.frontend")
        // Datenbank-Ergebnis an eine Session (optional, DataGrid aus dem Grid-Modul).
        bundledModule("intellij.grid.impl")
        bundledModule("intellij.grid.core.impl")
        bundledModule("intellij.grid.types")
        // Ab 2026.3 liegt die VCS-API im eigenen Plugin - nur beim Bauen gegen eine lokale 2026.3 nötig (2026.2 hat es nicht).
        if (platformLocalPath != null && file("$platformLocalPath/Contents/plugins/platform-vcs-plugin").isDirectory) bundledPlugin("com.intellij.platform.vcs")
        // Lokale 263.7307.352: Change liegt im Produktmodul lib/intellij.platform.vcs.core.jar, LocalChangeList in
        // lib/intellij.platform.vcs.shared.jar - beide nicht mehr im Klassenpfad von local(); ohne sie scheitern
        // TaskChangelists und HandoffToolWindowFactory (2026-11-28).
        for (m in listOf("intellij.platform.vcs.core", "intellij.platform.vcs.shared")) {
            if (platformLocalPath != null && file("$platformLocalPath/Contents/lib/$m.jar").isFile) bundledModule(m)
        }
    }
}

intellijPlatform {
    pluginConfiguration {
        // -PdevBuild=<zahl> hängt eine Build-Nummer an (0.2.0-dev.<zahl>): Die Sandbox lädt ein Plugin mit unveränderter
        // Version beim Hot-Reload nicht neu ("did not meet expectations"), mit neuer Version schon.
        version = providers.gradleProperty("pluginVersion").zip(providers.gradleProperty("devBuild").orElse("")) { v, dev ->
            if (dev.isBlank()) v else "$v-dev.$dev"
        }
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
        changeNotes = """
            <h3>1.19.1</h3>
            <ul>
              <li>The session tab overlay no longer opens when hovering editor tabs or another tab that covers a session
                  tab - only over the header of the visible session.</li>
            </ul>
            <h3>1.19.0</h3>
            <ul>
              <li>Session tab header: hover anywhere on it for an overlay with the model (large) and effort, the folder as a
                  link, context and plan limits as bars. Choose the model and effort right there - Handoff sends
                  <b>/model</b> or <b>/effort</b> to the session. The header itself shows model and effort.</li>
              <li>If Claude Code asks in the terminal (e.g. to confirm a model switch), the terminal comes to the front and
                  prompts wait instead of landing in that question.</li>
              <li>Header and overlay show a model or effort set with /model or /effort at once, not only after the next
                  answer. <b>/model</b> also suggests Opus 5.6 and Sonnet 5.6 by name.</li>
              <li>Hover the time of a prompt to see its full date.</li>
              <li>Links to files that no longer exist (e.g. cleared temp files) show why in a balloon, with
                  <b>Copy Path</b> and <b>Reveal Folder</b> - also in the link's context menu.</li>
              <li>Fix: copying an indented prompt pasted non-breaking spaces instead of spaces.</li>
            </ul>
            <h3>1.18.1</h3>
            <ul>
              <li>Session tab: <b>/advisor</b> is suggested when you type a slash command, and the status line tooltip
                  shows the advisor model.</li>
              <li>Fix: <b>/rename</b> sent while Claude was working stayed "Queued" in the session tab.</li>
            </ul>
            <h3>1.18.0</h3>
            <ul>
              <li>Session tab: <b>React</b> next to <b>Copy message</b> under Claude's last answer opens a small emoji picker
                  (👍 👎 ❤️ ❓ 🤷, your recent ones and more). The emoji goes to Claude as your next prompt. Prompts made of
                  only emojis are shown large.</li>
              <li>Session tab header: Files, Interrupt, Show Terminal and Resume are now framed icon buttons with tooltips;
                  the file count sits in the folder button.</li>
              <li>Files sidebar: images Claude creates in its scratchpad or a temp folder are no longer hidden as temp
                  files.</li>
              <li>Fix: indented prompts (pasted XML, code) kept their indentation only in the terminal - the session tab
                  now shows it too.</li>
              <li>Fix: a prompt starting with a tag (e.g. pasted XML) never showed up in the session tab and stayed
                  "Queued".</li>
            </ul>
            <h3>1.17.1</h3>
            <ul>
              <li>Fix: a long slash command sent from the session tab (e.g. <b>/compact</b> with instructions) did not run -
                  recent Claude Code versions took it for pasted text. It is now sent like a paste in the terminal.</li>
            </ul>
            <h3>1.17.0</h3>
            <ul>
              <li>Answer cards from your phone (experimental): while Remote Control is on, Claude writes each card into the
                  chat. Reply "yes"/"no", an option number or "ok" from the phone; the answer goes to the card in the IDE.
                  Handoff only accepts answers that are in a message you wrote, never one Claude wrote itself; secrets are
                  never answered this way.</li>
              <li>A card from a session with its own editor tab no longer pops up the Handoff tool window: the tab's icon
                  gets a blue dot until you select it.</li>
              <li>Commands run in the Run window now have <b>Rerun</b> and <b>Stop</b> in its toolbar.</li>
              <li>New tool <code>handoff_open_file</code>: Claude opens a file to read in the window of the session's
                  project, also files outside the project. <code>open -a</code> picked whatever IDE window was active
                  last.</li>
              <li>Session tab: file names Claude writes as <code>code</code> become links, also with spaces or in
                  subfolders, when exactly one file matches.</li>
              <li>Fix: <b>/effort</b>, <b>/model</b> and <b>/focus</b> sent while Claude was working stayed "Queued" in the
                  session tab.</li>
            </ul>
            <h3>1.16.2</h3>
            <ul>
              <li>While Claude session tabs are open, an update of Handoff no longer reloads the plugin on the fly - that
                  closed all session tabs and ended the Claude sessions in them. The IDE offers <b>Restart IDE</b> instead;
                  restart when your session is done. Without open session tabs, updates still need no restart.
                  <b>Updating to this version still runs the old code: finish your Claude sessions first.</b></li>
              <li>Fix: closing the session tabs during a plugin reload no longer ends the idle Claude sessions or forgets
                  the open tabs for the next start.</li>
              <li><b>Resume Claude Session…</b> is now <b>Open Claude Session…</b>: the session you pick opens in an editor
                  tab to read, without starting Claude - reading costs no tokens. <b>Resume</b> in the tab (or sending a
                  prompt) continues it. The dialog says which sessions it lists.</li>
              <li>Session tab: <b>⌘C</b> on selected text copies Markdown - bold, <code>code</code>, headings, links and the
                  numbers of lists stay. Apps that paste formatted text (mail, chat) still get it formatted.</li>
              <li>Database results: right-click the result tab for <b>Send Table to Claude Session</b> - all loaded rows,
                  without selecting every cell first. In the table itself it still sends the selected rows.</li>
              <li>Fix: the Handoff tool window stayed empty when its first card was an image to review (error
                  "getOrPut … is null").</li>
              <li>Fix: an error while updating a session tab showed up as an IDE error every 0.7 seconds; it is now logged
                  once and the next update tries again.</li>
            </ul>
            <h3>1.16.1</h3>
            <ul>
              <li>Fix: numbered lists in the session tab - a list continued after a paragraph goes on with "7." instead of
                  restarting at 1, and bullets under a numbered item show as a nested list instead of getting numbers
                  of their own.</li>
              <li>Fix: <b>/remote-control</b> sent while Claude was working stayed "Queued" in the session tab.</li>
            </ul>
            <h3>1.16.0</h3>
            <ul>
              <li>Session tab: <b>/usage</b> and <b>/status</b> show a card at the end of the conversation - plan limits,
                  context, cost and prompt cache, or version, model, effort and folders of the session.
                  <b>Open in terminal</b> shows Claude Code's own dialog with the rest.</li>
              <li>Fix: links in the session tab did not open with a left click while Claude was working.</li>
            </ul>
            <h3>1.15.0</h3>
            <ul>
              <li>Command sequences: <b>Skip…</b> next to a step leaves it out, with an optional reason for Claude ("already ran
                  it myself"); <b>Undo</b> takes it back. The finished card lists the steps that did not run, each with Copy.</li>
              <li>Session tab: card results (commands, questions, reviews …) show as a compact block "▸ Card h1 · …" that
                  expands to the full result, instead of a prompt bubble with the whole output.</li>
              <li>Fix: results of MCP tools (e.g. Handoff's own) were missing in the session tab ("no result yet").</li>
            </ul>
            <h3>1.14.0</h3>
            <ul>
              <li>Session tab: prompts wait while Claude Code asks whether you trust the folder; the tab shows the question
                  and sends them after "Yes, I trust this folder".</li>
              <li>Prompt history: Up/Down in the input (first/last line) brings back earlier prompts.</li>
              <li>Links in card texts open (files, web pages, settings, actions).</li>
              <li>Copy links in the conversation appear only under the mouse.</li>
              <li>Fix: a file path with "%" froze the session tab (no status, limits or new messages).</li>
              <li>Fix: usage bars in the header tooltip shrank to a thin line.</li>
            </ul>
            <h3>1.13.0</h3>
            <ul>
              <li><b>Files</b> in the session tab (also for opened .jsonl logs): a sidebar with every file of the session as a
                  card with a preview - written, edited or linked by Claude, attached by you (@, pasted images, paths in the
                  prompt). Filter by All / Claude / You and by type (Images, Text &amp; code, Other), temp files on demand.
                  A click jumps to the mention in the conversation and highlights it, the corner arrow opens the file.</li>
              <li>Plan limits and context as colored bars (green, yellow from 60 %, red from 85 %) with the time left until
                  the reset - in the session header tooltip and in the Usage tab.</li>
            </ul>
            <h3>1.12.1</h3>
            <ul>
              <li>A review request without a task no longer shows all local changes of the project (including those of other
                  sessions); Claude is asked to start a task and move its files there first.</li>
            </ul>
            <h3>1.12.0</h3>
            <ul>
              <li>Permission prompts ("Allow Bash …?") and questions from MCP servers (e.g. PhpStorm's "Allow Claude Code to
                  Read Database Data") as cards in the session tab; answered in the terminal, the card disappears.</li>
              <li>Database results: <b>Send to Claude Session &lt;title&gt;</b> (last used tab) and <b>Send to Claude Session…</b>
                  (any running session, also in other projects or IDEs). One row goes as a record, several as TSV.</li>
              <li>Claude keeps waiting for your answer on cards instead of moving on (can be relaxed in your CLAUDE.md).</li>
              <li>Notices below the input: warnings yellow, errors red, with icon; they fade after a few seconds (hover keeps them).</li>
              <li>Checklist cards: note field focused on click; files can be dropped into all small card inputs.</li>
              <li>Fix: 1.11.4 could not open a session tab of a running session (restore, reopen).</li>
              <li>Fix: a prompt suggestion next to "[⧉ 1 line selected]" was taken for typed text (warning, not offered in the tab).</li>
              <li>Fix: invisible characters (BOM, zero-width …) and a trailing @file made Claude Code swallow the Enter.</li>
              <li>Fix: text already in the terminal input is joined with a space; the same prompt there is not sent twice.</li>
            </ul>
            <h3>1.11.4</h3>
            <ul>
              <li>Fix: after an API error (e.g. "Login reached its time limit") the tab no longer stays on "Claude is working…".</li>
              <li>Sessions in a Handoff tab get a short reminder with every prompt to hand over commands, questions, test steps
                  and reviews as cards.</li>
              <li>File and folder links show their path as tooltip (relative inside the project, absolute outside).</li>
              <li>Resuming a session: the tab shows "Resuming session…" with the spinner until it has loaded.</li>
              <li>Resume Claude Session dialog: filter field (title, first prompt, folder).</li>
            </ul>
            <h3>1.11.3</h3>
            <ul>
              <li>Fix: a "%" in a message (e.g. SQL <code>LIKE '/x/%'</code>) stopped the session tab from updating; a
                  faulty entry no longer stops the rest of the transcript.</li>
              <li>Fix: after using a SQL console the first Enter did not send; refused sends now show a red hint that stays.</li>
              <li>Fix: the "working" spinner could disappear while Claude was still working.</li>
              <li>@ completion suggests folders too; file names with "+" are linked.</li>
            </ul>
            <h3>1.11.2</h3>
            <ul>
              <li>Fix: 1.11.1 failed to run in PhpStorm 2026.1 and 2026.2 (built against the wrong platform).</li>
            </ul>
            <h3>1.11.1</h3>
            <ul>
              <li>Closing an idle session tab now ends the Claude Code process of its terminal; before, it kept running
                  without a terminal and swallowed the next prompt sent from the reopened tab ("Running…" forever).</li>
              <li>Prompts go to a waiting session only while its hook still listens; slash commands are not sent where they
                  cannot run.</li>
              <li>Resuming with a command that opens a dialog (<code>/help</code>, <code>/mcp</code> …) brings the terminal
                  to the front.</li>
            </ul>
            <h3>1.11.0</h3>
            <ul>
              <li><b>Sessions</b> tab: every Claude Code session of the project with its state (waiting, working, done), title,
                  folder, model, context use and running task; <b>Show in Editor</b> / <b>Open in Editor</b> and
                  <b>Show Terminal</b> per session.</li>
              <li>One task per session: several sessions in the same project each keep their own changelist. Files a session
                  changes with Edit or Write go to its changelist, even while another task's changelist is active; a session
                  ends and reviews only its own task.</li>
              <li>Remote Control button (globe) in the session tab runs <code>/remote-control</code> and turns blue while
                  the session is connected.</li>
              <li><b>Copy</b> for code blocks and whole messages in the session tab, and on command cards for running a
                  command yourself.</li>
              <li>Fixes: a late result is never handed to Claude twice; resuming a session keeps its tab in place; a review
                  from a session without a task leaves out the other sessions' tasks; a Claude Code started from inside a
                  session (by a script or tool) no longer takes over that session's tab.</li>
            </ul>
            <h3>1.10.0</h3>
            <ul>
              <li>Checklists for manual tests (<code>handoff_checklist</code>): each step with a checkbox and a note, the
                  results go back to Claude in one go.</li>
              <li>Secrets (<code>handoff_request_secret</code>): you type a password or token into a card, Handoff writes it
                  into the file (e.g. <code>.env</code>) and Claude never sees it; a warning if Git does not ignore the file.</li>
              <li>Rewind per prompt: <b>↶</b> next to a prompt in the session tab goes back to before it (code, conversation
                  or both).</li>
              <li><b>Open in Handoff</b> in the terminal's context menu shows the Claude Code session of that tab; terminal
                  tabs are found by process, also after a plugin update.</li>
              <li>Line notes are kept across restarts and can be attached to deleted lines in the diff; the note window
                  closes when you click elsewhere and keeps the text.</li>
              <li>Pasted file paths become short tokens in the prompt field like dropped files.</li>
              <li>Fixes: cards appear in the session tab that sent them, closing a file opened from a session tab returns to
                  it, terminal tab names no longer flicker, prompts sent while Claude was idle show in the right place,
                  card inputs keep the focus while other sessions change.</li>
            </ul>
            <h3>1.9.1</h3>
            <ul>
              <li>The description and the guide now cover session logs: any Claude Code <code>.jsonl</code> transcript opens as a
                  readable conversation (<i>Text</i> at the bottom shows the file), with resume and Markdown export.</li>
            </ul>
            <h3>1.9.0</h3>
            <ul>
              <li>Slash list: values from the <code>argument-hint</code> of commands and skills (also your own, e.g.
                  <code>[dev|staging|live]</code>), the current <code>/model</code> and <code>/effort</code> marked with a dot,
                  <code>/mcp</code> with its actions and servers, <code>/help</code> with the commands, <code>/cd</code> and
                  <code>/add-dir</code> with folders. A grey line shows what a command expects.</li>
              <li>Commands, skills and <code>@</code> files come from the session's working folder (outside the project too).</li>
              <li>Commands that open a dialog in the terminal (<code>/mcp</code>, <code>/config</code> …) bring the terminal to the front.</li>
              <li>After <code>/cd</code> the header follows the new folder and the tab keeps its session and transcript.</li>
              <li>Fixes: unknown commands no longer stay "Running…"; the view no longer jumps up when the Handoff window opens.</li>
            </ul>
            <h3>1.8.1</h3>
            <ul>
              <li>After <code>/model </code> and <code>/effort </code> the slash list suggests their values; without a value they ask for
                  one instead of opening Claude Code's picker in the terminal (which made the session look stuck).</li>
              <li>Image cards with several images have <b>Approve All</b> for previews that are not variants.</li>
              <li>A typed note always goes to Claude, also with <i>Dismiss</i> or the ✕.</li>
              <li>Fixes: the eye on image tiles shows again on hover; a late result goes only to the session that sent the card;
                  the time in a prompt bubble sits in its first line.</li>
            </ul>
            <h3>1.8.0</h3>
            <ul>
              <li>Session tab: prompts as speech bubbles with the time, tool steps open with input and output, errors, durations
                  and changed files as grey lines, older entries on demand, <b>⌘F</b> to search.</li>
              <li><b>Open Session Log (.jsonl)</b> shows the raw transcript readable; <b>Export Session as Markdown…</b>.</li>
              <li>The header tooltip shows status, folder, model, effort, context and each plan limit with its reset time;
                  plan limits stay when a fresh session reports none.</li>
              <li>Drawings go into the prompt as a short <i>[Drawing #2]</i> instead of a long cache path.</li>
              <li>Notes: the <b>+</b> works in one-sided diffs too, one note per line, and <b>Send to Claude…</b> on the notes card
                  sends them to a running or a new session.</li>
              <li>Cards: <b>✕</b> on hover, <b>Dismiss All Claude Messages</b>, option <i>Remove Cards on Dismiss</i>; with the session
                  tab in front, its cards show there only.</li>
              <li>Sessions of other IDEs and projects no longer show up as cards.</li>
              <li>Fixes: the first Enter after switching files no longer warns about editor hints in the terminal input.</li>
            </ul>
            <h3>1.7.1</h3>
            <ul>
              <li>The plugin icon shows again in the Marketplace and the Plugins dialog.</li>
            </ul>
            <h3>1.7.0</h3>
            <ul>
              <li>A prompt from the session tab is held back if the terminal input already holds text (e.g. an <code>@file</code>
                  from <i>Send to Claude Code</i>) - a hint shows it; send again to send both.</li>
              <li>Session tabs and their terminals survive a branch switch that restores the editor tabs.</li>
              <li>The <i>New/Resume Claude Session…</i> buttons show in the 2026.3 Home window of IntelliJ IDEA and PyCharm too.</li>
              <li>Fewer experimental terminal API calls (one wrapper).</li>
            </ul>
            <h3>1.6.2</h3>
            <ul>
              <li><code>/resume</code> in the session tab lists the sessions of the working folder too (e.g. from the IDE's home
                  project) and resumes the chosen one in its own tab instead of the terminal picker.</li>
              <li>Terminal tabs are named <i>Claude (Handoff) &lt;title&gt;</i>. Closing an idle session tab closes its terminal;
                  empty Handoff terminal tabs left after an IDE restart are cleaned up. Other terminal tabs are never touched.</li>
              <li>Web links with brackets, like <code>edit[pages][5693]=edit</code>, are linked completely.</li>
            </ul>
            <h3>1.6.1</h3>
            <ul>
              <li>Permission prompts in the session tab show the full command (or file) Claude wants to run above Yes/No.</li>
              <li>The guide notes that the <code>@</code> list works in projects only, not in the IDE's home project.</li>
            </ul>
            <h3>1.6.0</h3>
            <ul>
              <li><b>Draw on images</b>: a pen, an arrow and a double arrow in the image viewer, with six colors and three line widths
                  (⌘Z undoes the last drawing).
                  Claude gets a copy of the image with your drawing on top; marks stay separate as areas with notes.</li>
              <li>Session tab: <b>Ctrl+Enter</b> (or Cmd+Enter) sends right away while Claude works, like in the terminal.</li>
              <li>Slash commands Claude suggests become links, also in code blocks: <b>▶</b> runs one, a click on it puts it into
                  the prompt field.</li>
              <li>Type <code>@</code> in the prompt field to pass a file as context: open files first, from two letters on
                  also files from the whole project; the slash list works in
                  the middle of a prompt too and stays next to what you type.</li>
              <li>Dropped and pasted files show short as <i>[Image #1]</i> and act like one character; hover shows path and preview.</li>
              <li>Commands Claude runs in the background show as one grey line in the conversation and in the header until they end.</li>
              <li>The suggested next prompt no longer starts with the name of the file open in the editor.</li>
              <li>Sessions started from Handoff are told to hand over commands, questions and reviews as cards.</li>
              <li>Cards: the main button (Approve, Send, Run, Choose) is highlighted, Dismiss has a cross - no need to read them.</li>
              <li>Short replies of local commands like <i>Compacted</i> show as a grey line instead of a box.</li>
              <li>The session tab takes the name set with <code>/rename</code>; ▶ shows the command right away; the slash list
                  shrinks while you type; the caret stays visible next to the grey suggestion.</li>
              <li>Fixes: local commands like <code>/rename</code> no longer stay "Queued"; long commands are no longer cut off in
                  their card; a link to a folder selects it in the Project view (or shows it in Finder) instead of
                  opening the browser; dictation in a card of the Handoff tool window no longer stops when another session changes state.</li>
            </ul>
            <h3>1.5.2</h3>
            <ul>
              <li>Cards show only in the session tab they belong to - a question from another session no longer appears in the open tab;
                  a card for a session in the background opens the Handoff tool window.</li>
              <li>A dot in front of the tab title marks sessions that wait for you (card, permission, question).</li>
              <li>The note and answer fields of the cards get the dictation button (macOS).</li>
              <li>After <code>/compact</code> the summary is folded into one line instead of filling the conversation.</li>
              <li>The conversation no longer jumps up when a card arrives or is answered while the tab is in the background.</li>
              <li>Claude's pinned messages take at most 40 % of the Handoff window and scroll on their own.</li>
            </ul>
            <h3>1.5.1</h3>
            <ul>
              <li>Esc in the session tab's prompt field interrupts Claude, like in the terminal.</li>
              <li>Names of settings pages and IDE actions written in bold become links in the session tab (exact matches only);
                  sessions started from Handoff are told to look up action ids with <code>search_ide_actions</code> and link them.</li>
              <li>The suggested prompt stays visible while the prompt field has the focus, with a hint that Tab takes it.</li>
              <li>The prompt field no longer stops taking keys after sending a dropped image or dictated text.</li>
              <li>After an interrupt the tab and the cards no longer keep showing "Claude is working…"; the interrupt shows as a grey note.</li>
            </ul>
            <h3>1.5.0</h3>
            <ul>
              <li><b>Claude Code's own questions in the session tab</b>: when Claude asks with options (AskUserQuestion), the question
                  shows as a card in the tab and the Handoff tool window; your answer goes straight back to Claude.
                  <i>Answer in Terminal</i> hands it to the terminal dialog instead.</li>
              <li><b>Suggested prompt</b>: the next prompt Claude Code suggests shows grey in the empty prompt field; Tab takes it.</li>
              <li><b>Dictation</b> (macOS): microphone button above Send starts the system dictation into the prompt field.</li>
              <li>The session tab shows a spinner while Claude works (the speech bubble of the Handoff icon being traced), the
                  Handoff icon when it is done.</li>
              <li>A session that no longer runs (e.g. after an IDE restart) takes a prompt again: <i>Send</i> resumes it with that prompt.</li>
              <li>Session tab header no longer overlaps on narrow tabs; the status and path shorten instead.</li>
              <li>Hooks are updated automatically (new PreToolUse hook for AskUserQuestion).</li>
            </ul>
            <h3>1.4.1</h3>
            <ul>
              <li>Session tabs and guide tabs follow a theme switch (prompt backgrounds stayed dark after Dark → Light).</li>
            </ul>
            <h3>1.4.0</h3>
            <ul>
              <li><b>New Claude Session in Folder…</b>: start a session in another folder, outside the project too; its cards and
                  tab show in this project.</li>
              <li><b>Resume Claude Session…</b>: pick an earlier session of the project (title or first prompt, date, prompts) and
                  continue it in an editor tab. Both in ⌘N / File | New and the tool window's ⋮ menu.</li>
              <li>PhpStorm 2026.3: <i>New Claude Session…</i> and <i>Resume Claude Session…</i> (latest sessions of all folders) as buttons in the new welcome tab.</li>
              <li>Session tabs show the session's folder in the header (click to reveal) and as tooltip; the tab title is the
                  session's name ("New Session" until it has one), with the folder if it is not the project.</li>
              <li><b>/</b> button above <i>Send</i>: all slash commands with a short description; run one right away or insert it
                  at the cursor in the prompt.</li>
              <li>Tool calls in a row collapse to one line ("▸ 12 steps · last step"); click to expand.</li>
              <li>A queued prompt no longer shows twice once Claude has picked it up.</li>
              <li>Multi-line prompts from the session tab arrive as typed text, without the <code>&lt;pasted_content&gt;</code> markers
                  Claude Code adds to pasted text (visible in Remote Control); prompts with those markers show in the tab again.</li>
              <li>Answers Claude no longer waits for (e.g. an image approved with marked areas after Claude finished) go to the
                  session as a prompt instead of getting lost.</li>
              <li>Image viewer: double-click a note to edit it.</li>
              <li>Image cards show the current file when Claude overwrites an image under the same name.</li>
              <li>Sessions started from Handoff are told to show images through <code>handoff_show_images</code> instead of opening them.</li>
            </ul>
            <h3>1.3.1</h3>
            <ul>
              <li>New cards no longer pop up the Handoff tool window while a session tab is in front; the card shows in the tab.</li>
            </ul>
            <h3>1.3.0</h3>
            <ul>
              <li><b>Claude sessions in editor tabs</b>: <i>New Claude Session</i> (also in ⌘N / File | New) starts Claude Code in a terminal tab in the
                  background and shows the session in an editor tab, the conversation formatted, a prompt field at the bottom.</li>
              <li>Prompts go to the terminal as if typed, so slash commands like <code>/clear</code> work; buttons for permission
                  questions, <i>Interrupt</i> and <i>Show Terminal</i>.</li>
              <li><code>/show-in-editor</code> in a Claude Code session opens its editor tab; cards have <i>Open in Editor</i>.</li>
              <li>Plan limits (5 hours, week), model and context use in the session tab's header.</li>
              <li>Suggestions for slash commands when you type <code>/</code>; a spinner below the last prompt while Claude works.</li>
              <li>Links in Claude's messages open files (with line), settings pages and IDE actions; plain URLs and paths become
                  links too, right-click for Reveal in Finder, Open in Terminal and Copy. New sessions are told to link a lot.</li>
              <li>Drop images onto the prompt field or paste a screenshot; Claude gets the file path. Mark areas with a note right
                  there, as in the image viewer.</li>
              <li>Image viewer: drag on a free spot to draw a frame right away (no pen button any more), click a frame to select it.</li>
              <li>Waiting Handoff cards (commands, questions, reviews) also show at the end of the conversation in the session tab. Session tabs open again after
                  a restart; <i>Resume in Terminal</i> continues a session that no longer runs.</li>
              <li>"Claude is working…" card after a prompt, until Claude is done.</li>
              <li>Editor tabs of Handoff show the Handoff icon. System notifications work again in 2026.3.</li>
              <li>Note: starting sessions and sending input uses the IDE's terminal API, which JetBrains marks as experimental.
                  It may change in future IDE versions; Handoff then turns off only this part.</li>
            </ul>
            <h3>1.2.0</h3>
            <ul>
              <li><b>Questions with options</b> (<code>handoff_ask</code>): Claude asks one or more questions as a card (Back/Next),
                  one answer or several per question, each option with a short description, plus a field for your own answer.</li>
              <li><b>Handoff Tools…</b>: calls per tool, and per tool switches for the CLAUDE.md instruction and the permission
                  (<code>permissions.deny</code>).</li>
              <li>Cards in chronological order, newest at the bottom or on top (⋮ menu); Claude's messages pinned to the bottom
                  of the Commands tab (can be switched off). The guide moved into the ⋮ menu.</li>
              <li><b>Claude is done</b>: the card shows the start of the message formatted, <i>Open Full Message</i> shows all of it in
                  an editor tab, and a field sends your next prompt straight to that Claude Code session.</li>
              <li><b>Update CLAUDE.md…</b>: pick the Handoff instructions your CLAUDE.md is missing and send them to a waiting Claude
                  Code session, or copy the prompt. The Usage tab shows which Handoff tools Claude calls.</li>
              <li>Once set up, the empty Commands tab shows one line instead of the setup steps.</li>
              <li>System notifications show Claude's messages without Markdown characters; clicking one brings the right project
                  window to the front (2026.2 and later).</li>
            </ul>
            <h3>1.1.0</h3>
            <ul>
              <li><b>Review with line notes</b>: Claude asks you to review its changes (<code>handoff_request_review</code>). Open the
                  diff from the card, attach notes to single lines (hover a line and click the <b>+</b>, or <i>Add Note for Claude…</i> in the
                  context menu of the diff or editor), then approve or send the notes back. Notes left without a review are fetched with
                  <code>handoff_get_notes</code>.</li>
              <li><b>Command sequences</b>: several commands as one card (<code>handoff_propose_sequence</code>). Run them all or
                  step by step; the sequence stops at the first command that fails, and Claude gets exit code and output per step.</li>
              <li><b>Claude is waiting</b> (optional, <i>Show When Claude Is Waiting</i> in the tool window's menu): a card and a
                  notification when a Claude Code session in the project is done or needs your input. Set up through Claude Code hooks.</li>
              <li><b>Notifications</b>: a system notification when something is waiting while the IDE is in the background, a dot
                  on the tool window icon and a count on the <i>Commands</i> tab.</li>
            </ul>
            <h3>1.0.1</h3>
            <ul>
              <li>Setup help in the empty <i>Commands</i> tab: link to the MCP server settings and a ready-made CLAUDE.md snippet.</li>
              <li>Built-in guide (<b>?</b> in the tool window header): setup, a CLAUDE.md prompt per feature and what's new.</li>
              <li>A short notice after updates that bring new features.</li>
              <li>The plugin unloads more cleanly on update.</li>
            </ul>
            <h3>1.0.0</h3>
            <ul>
              <li>First release. Claude Code proposes commands you should run yourself (deploys, logins, releases); run, edit or
                  dismiss them in the <i>Handoff</i> tool window, exit code and output go straight back to Claude.</li>
              <li>One changelist per Claude task.</li>
              <li>Images to review or choose from, with a viewer to mark areas and add notes for Claude.</li>
              <li><i>Memory</i> tab: CLAUDE.md files, imports and project memory with token estimates and warnings.</li>
              <li><i>Usage</i> tab: tokens per day and session, optionally the 5-hour and weekly plan limits.</li>
            </ul>
        """.trimIndent()
    }

    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
            .orElse(providers.gradleProperty("jetbrainsMarketplaceToken"))
    }

    pluginVerification {
        ides {
            platformLocalPath?.let { local(it) }
            create(IntelliJPlatformType.PhpStorm, providers.gradleProperty("verifyOldestVersion").get())
            create(IntelliJPlatformType.PhpStorm, providers.gradleProperty("verifyNewestVersion").get())
        }
    }
}

// Apache 2.0 verlangt, dass LICENSE und NOTICE mit dem Plugin verteilt werden.
tasks.jar {
    from(files("LICENSE", "NOTICE")) { into("META-INF") }
}

// Fester JAR-Name: Die Sandbox erkennt beim Hot-Reload nur eine geänderte, keine neu benannte Datei.
tasks.composedJar {
    archiveVersion.set("")
}

// Für Screenshots wird das Demo-Projekt an einen neutralen Ort kopiert, damit kein lokaler Benutzerpfad im Bild erscheint.
val screenshotProjectDir = "/Users/Shared/handoff-demo"
val prepareScreenshotProject = tasks.register<Sync>("prepareScreenshotProject") {
    from("marketplace/demo-project")
    into(screenshotProjectDir)
    // Als Git-Repo mit einem Commit, damit der Helfer eine Änderung samt Diff zeigen kann (Review-Screenshot).
    val dir = screenshotProjectDir
    doLast {
        fun git(vararg args: String) = ProcessBuilder(listOf("git", "-c", "user.name=Demo", "-c", "user.email=demo@example.com") + args)
            .directory(File(dir)).redirectErrorStream(true).start().apply { inputStream.readBytes() }.waitFor()
        File(dir, ".git").deleteRecursively()
        git("init", "-q", "-b", "main"); git("add", "-A"); git("commit", "-q", "-m", "Initial commit")
    }
}

tasks.runIde {
    jvmArgs("-Didea.trust.all.projects=true")
    // Eigener fester MCP-Port für die Sandbox (den Server selbst einmal in den Sandbox-Settings einschalten), damit Claude Code
    // parallel zur normalen IDE gegen die Sandbox testen kann. Neue Builds per
    // `./gradlew prepareSandbox_runIde -PdevBuild=$(date +%s)` lädt die laufende Sandbox ohne Neustart nach (autoReload).
    jvmArgs("-Didea.mcp.server.force.port=" + (providers.gradleProperty("sandboxMcpPort").orNull ?: "64499"))
    autoReload = true
    // Sandbox: Neuladen trotz offener Session-Reiter erlauben (UpdateGuard), sonst ginge der Hot-Reload nach jedem Build nur
    // mit Neustart. -PupdateGuard lässt die Sperre an (Handtest 56).
    if (!providers.gradleProperty("updateGuard").isPresent) jvmArgs("-Dhandoff.reloadWithSessions=true")
    // Hot-Reload: Ein "required" bzw. per plugin.path eingebundenes Plugin lässt sich nicht entladen ("expected not to be
    // loaded but was included in the module graph"). Ohne beide lädt die Sandbox es normal aus plugins_runIde.
    doFirst {
        val providers = jvmArgumentProviders.toList()
        jvmArgumentProviders.clear()
        providers.forEach { p ->
            jvmArgumentProviders.add(CommandLineArgumentProvider {
                p.asArguments().filterNot { it.startsWith("-Didea.required.plugins.id=") || it.startsWith("-Dplugin.path=") }
            })
        }
    }
    if (screenshotDir != null) {
        dependsOn(prepareScreenshotProject)
        args(screenshotProjectDir)
        jvmArgs("-Dhandoff.screenshots=${file(screenshotDir).absolutePath}")
        // -PscreenshotsOnly=cards: nur die Prüfkarten (Prüfliste, Geheimnis) aufnehmen, für Prüfbilder ohne den ganzen Lauf.
        providers.gradleProperty("screenshotsOnly").orNull?.let { jvmArgs("-Dhandoff.screenshots.only=$it") }
    } else {
        providers.gradleProperty("openProject").orNull?.let { args(it) }
    }
}

// Ohne -Pscreenshots bleibt aus dem Build-Cache sonst ein leeres screenshot/-Verzeichnis in den Jars.
tasks.withType<Zip>().configureEach {
    includeEmptyDirs = false
}

// Release nie gegen die lokale IDE bauen: 1.11.1 war gegen 2026.3 gebaut und lief unter 2026.1/2026.2 nicht
// (FileEditorManager.Companion, 2026-11-22). Vor dem Veröffentlichen local.properties wegbenennen.
tasks.named("publishPlugin") {
    // Plain value, not the script variable: doFirst must not reference the script (configuration cache).
    val localPlatform = platformLocalPath != null
    doFirst {
        if (localPlatform) throw GradleException(
            "platformLocalPath is set (local.properties): rename local.properties and rebuild against platformVersion before publishing."
        )
    }
}
