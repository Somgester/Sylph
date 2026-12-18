# Architecture

[Documentation index](README.md) · [Complete file reference](file-reference.md)

Sylph is a JavaFX desktop editor. Production classes live in the
`dev.somgester.sylph` package in the Gradle `app` module. Most implementation
classes are package-private. The diagrams show who owns state and how it moves
between the UI, workers, and external processes.

## Overview

```mermaid
flowchart TD
    entry["App"] --> app["EditorApp<br/>Scene and lifecycle"]
    app --> chrome["EditorChrome<br/>Menus and toolbar"]
    app --> tabs["TerminalWorkspace<br/>Editor and terminal tabs"]
    app --> pages["Settings, Account,<br/>Work Mode and Plan Mode"]
```

| If you are changing… | Start here |
| --- | --- |
| Editable text, selection, or undo | [Document state and editing](#document-state-and-editing) |
| Saving, autosave, or workspace changes | [File operations and autosave](#file-operations-and-autosave) |
| Token colors or rendered previews | [Highlighting and previews](#highlighting-and-previews) |
| File search, shortcuts, or reload | [Command palette and window reload](#command-palette-and-window-reload) |
| Shells or agent session restore | [Terminal lifecycle](#terminal-lifecycle) · [Herdr sessions and themes](#herdr-sessions-and-themes) |
| Sign-in or tool pages | [Account sign-in](#account-sign-in) · [Work Mode and Plan Mode](#work-mode-and-plan-mode) |
| Background tasks or cleanup | [Thread boundaries and disposal](#thread-boundaries-and-disposal) |

`EditorApp` coordinates the scene, dialogs, foreground file actions, and shutdown.
`EditorEditMenu` tracks the focused editor, terminal, or text field. It retains
that target when the menu takes focus and rechecks it when an action is invoked.
`AppSettings` supplies shared preferences, including theme and autosave.

## Document state and editing

```mermaid
flowchart TD
    tab["EditorDocument · one per file tab"] --> view["EditorView<br/>RichTextFX CodeArea"]
    tab --> session["EditorSession"]
    view <-->|"Range edits and text updates"| session
    session --> buffer["PieceTable and LineIndex<br/>Text and line offsets"]
    view --> history["EditorUndoManager<br/>Owns EditHistory"]
```

- **Text and history.** The session validates batches of UTF-16 edits, normalizes
  inserted line endings to LF, and publishes completed text snapshots.
  `EditorUndoManager` connects the view to bounded history, including compound
  changes and grouped typing. Style updates stay out of the edit and save paths.
- **Tabs.** Opening a path that is already open selects its tab, including through
  a filesystem alias. Switching tabs preserves cursor, selection, and undo.
  No document tab opens on startup or replaces the last file when it closes.
  A double-click on empty editor space or blank tab-bar space starts an unsaved
  document.
- **Canvas.** `EditorCanvasPreview` starts read-only. **Edit in Canvas** uses the
  same session, selection, undo, and autosave as the source editor. Canvas
  lays out visible rows from the line index and uses shared glyph metrics for
  painting and hit testing. Its viewport follows document identity: open or
  clear resets it, Save As preserves it, and edits clamp it to the new bounds.

The [editor core guide](editor-core.md) covers buffer internals, Canvas
scrolling and selection, input composition, accessibility, and language features.

## File operations and autosave

```mermaid
flowchart TD
    actions["EditorApp<br/>Foreground actions"] --> session["EditorSession"]
    autosave["AutoSaveController<br/>One per document"] -->|"Save with known path"| session
    session -->|"File worker"| files["EditorFileService<br/>Read and write documents"]
    session -->|"File worker"| workspace["WorkspaceFileService<br/>Create and delete entries"]
    files <--> disk[("Filesystem")]
    workspace --> disk
```

- **Open and save.** `EditorFileService` reads regular UTF-8 files and returns
  normalized text with the detected line-ending convention, BOM flag, and a
  content digest. To replace an existing file, it checks the digest, writes a
  temporary sibling, rechecks, and atomically moves the new file into place.
  An unchanged save to the original path returns after the first check. New
  destinations are created without replacement. A concurrent writer can still
  race the final step. Files are held in memory in full.
- **Save As and autosave.** Untitled tabs need an explicit Save As destination.
  Once a tab has a path, its controller can autosave it even while another tab
  is active. Timers use generation numbers to invalidate stale callbacks.
  Save As updates the path and preserves editing history.
- **Foreground protection.** Close Tab, Close All Tabs, and Reload Window check
  dirty documents before disposal. File actions suspend autosave across
  confirmations, choosers, and the associated file work. The sidebar uses the
  foreground and editing-blocked state, so a background save does not make it flash.
- **Workspace changes.** The file service validates containment and names,
  creates without replacement, and uses secure directory handles for deletion
  without following symlinks. `EditorApp` finds affected tabs before deletion and
  closes them only when it succeeds. When no file tab is open, a separate session
  supplies a file worker for workspace actions.

See the [editor guide](editor-guide.md) for file rules and commands.

## Highlighting and previews

```mermaid
flowchart TD
    edits["Editor text changes"] --> syntax["SyntaxHighlighter<br/>Debounce and revision checks"]
    syntax --> worker["SyntaxTokenizer and SyntaxStyles<br/>Tokenize and build patches"]
    worker --> views["CodeArea and Canvas colors"]
    edits --> preview["MarkdownPreview"]
    preview --> render["MarkdownRenderer and MarkdownHtml<br/>Parse and sanitize"]
    render -->|"HTML via MarkdownPreview"| page["Markdown WebView"]
```

- **Syntax.** The worker tokenizes immutable text snapshots using bundled
  grammars. The highlighter applies style patches on JavaFX only for the current
  revision. Canvas paints the same token colors on its visible rows.
- **Markdown.** CommonMark parses tables and strikethrough. Sanitizing the
  generated HTML body preserves paired markup and block structure. The preview
  uses a restrictive content policy and disables JavaScript. `MarkdownPreview`
  preserves scroll when refreshing the same document.
- **Theme.** `dark.css` and `light.css` define JavaFX colors used by `shell.css`,
  `editor.css`, and `settings.css`. The renderer embeds `markdown.css` into
  preview HTML as browser CSS.

See [syntax highlighting](syntax-highlighting.md) for grammar maintenance.
[Language servers](language-servers.md) covers optional completion, hover,
definitions, and diagnostics.

## Command palette and window reload

```mermaid
flowchart TD
    input["Palette query"] --> palette["CommandPalette"]
    palette -->|"File query"| worker["File-search worker<br/>Runs PaletteFileSearch"]
    worker -->|"Current path matches"| palette
    palette -->|"Chosen command or file"| app["EditorApp"]
```

The palette is an in-scene overlay. `EditorShortcuts` supplies commands and
`EditorApp` handles guarded file opens. File search uses a cancellable worker with
a result cap and skips dependency and cache directories and symlinks. Query
revisions prevent stale results from opening. `PaletteMatch` provides
case-insensitive term matching and highlight ranges. Typing `open <name>`
filters by filename prefix and requires a choice when several paths match.
`RecentFiles` stores a bounded history updated after successful foreground
opens and saves.

Reload checks dirty tabs, disposes scene resources, then restores saved paths,
the selected file, the workspace folder, and window size. The separate
`LocalUpdateMonitor` survives reload. When `run.sh` supplies `SYLPH_UPDATE_ROOT`,
the monitor checks checkout inputs locally every 10 seconds and shows one
nonmodal notice if they change. The next launcher run lets Gradle rebuild.

## Terminal lifecycle

```mermaid
flowchart TD
    tabs["TerminalWorkspace"] --> view["TerminalView<br/>Local xterm.js WebView"]
    view -->|"Input, resize, and drain callbacks"| bridge["TerminalBridge"]
    bridge -->|"Input and resize"| session["TerminalSession"]
    session <-->|"pty4j"| shell["System shell or Herdr CLI"]
    session -->|"Output via JavaFX"| view
```

`TerminalWorkspace` places terminals in the editor tab strip or the bottom
panel. Hiding the panel keeps its processes alive. Duplicate starts a fresh
terminal in the same initial folder. Closing a terminal releases its streams and
terminates the PTY child and its observed descendants. A detached Herdr server
can keep running.

Startup and I/O run off JavaFX. On Unix the PTY startup gate waits for valid
rows and columns. `TerminalView` sends output to xterm.js one chunk at a time.
The bridge's drain callback releases the reader for the next chunk.
`TerminalPage` embeds local assets with a script nonce and a restrictive
content policy in a dedicated WebView.

## Herdr sessions and themes

```mermaid
flowchart TD
    hook["Agent hook or launcher"] -->|"Session and pane IDs"| capture["KiroSessionCapture<br/>Authenticated loopback"]
    capture --> tracker["HerdrTabTracker"]
    tracker --> store[("HerdrSessionStore<br/>last-session.json")]
    store -->|"Restore references"| reopen["Herdr chooser or bare herdr"]
    reopen --> herdr["Attach to the named Herdr session"]
```

- **Capture.** Sylph stores restore references, including agent, chat ID, and
  working directory per internal pane. Conversation history stays with Kiro,
  Codex, or Claude Code. Window and session endpoints scope capture to the
  owning Sylph instance, and the tracker serializes writes with tab lifecycle events.
- **Restore.** Herdr stays closed on startup and reload. On request, Sylph
  looks up the folder's named sessions. It focuses the last used open tab if
  there is one, or the most recently closed tab if there is one. Exiting
  preserves open-tab records. Explicit tab close removes the tab from the
  open list and retains the most recently closed tab for that folder.
  Herdr restores its saved layout, and Sylph can recover a recorded chat in an
  existing idle pane if Herdr's own resume reference is missing.
- **Themes.** `HerdrThemeImporter` runs bundled scripts on a background thread
  to validate and install TOML in an isolated Herdr profile. Successful imports
  update the selection on JavaFX. Failed imports keep the previous theme.

See the [terminal guide](terminal.md) for shortcuts, hook setup, and detailed
restore behavior.

## Account sign-in

```mermaid
sequenceDiagram
    participant App as Sylph
    participant Browser
    participant Keycloak
    App->>Browser: Open sign-in
    Browser->>Keycloak: Sign in
    Keycloak-->>Browser: Redirect to loopback
    Browser->>App: Return code<br/>to loopback
    App->>Keycloak: Exchange code<br/>for tokens
    App->>App: Verify ID token
```

Account sign-in is optional. `AccountController` runs the browser flow in the
background with PKCE. `OAuthCallback` validates callback state on a loopback
listener, and `OidcClient` verifies the returned identity before the UI uses it.
See [authentication](authentication.md) for setup and callback details.

## Work Mode and Plan Mode

`StartupModePage` offers the editor or Work Mode when Sylph starts without
arguments. An explicit workspace argument opens through `EditorApp` directly.
After showing the window, `EditorApp` lets the chooser read its greeting
through the local synthesizer when configured. Leaving the chooser cancels it.
The chooser can also use the local speech-to-text control. When the greeting
finishes, it records one utterance and stops on trailing silence or a timeout.
The transcript can select either mode.

`WorkModePage` plays local examples or receives line-by-line events from a
configured endpoint on a background thread. `WorkModeReveal` buffers lines
while playback is paused. Follow-ups for provider responses use a separate
request to the same endpoint. The examples and local demo use `WorkModeExamples`.
The loopback Python backend applies effort guidance and optional per-tier model
overrides. It can require a local access token, limits concurrent responses,
and can log response metadata.

`PlanModePage` drafts an editable plan from the goal, success criteria, chosen
references, and feasibility notes. `PlanModeSources` searches workspace paths
locally. Its Wikipedia tab sends the terms entered in that tab to English
Wikipedia. `PlanModeFeasibility` guides the user through evidence, blockers,
and open questions offline.

Both pages return to the open editor. See the [editor guide](editor-guide.md)
for setup and usage.

### Local voice

- **Input.** `WorkModeVoiceInput` starts a worker that captures microphone audio
  through Java Sound. `LocalSpeechToText` runs the configured Whisper CLI on a
  temporary WAV file. The transcript returns to the prompt for review before
  submission. The worker cleans up its temporary audio and transcript files.
- **Output.** `WorkModeSpeechPlayback` passes the selected explanation to
  `LocalTextToSpeech`, which runs eSpeak NG to synthesize a WAV for Java Sound.
  Closing the thought bubble, pressing Resume, or leaving Work Mode cancels
  active playback.
- **Narration.** `WorkModeNarration` reads newly revealed explanations one
  sentence at a time when enabled. The UI waits before revealing the next
  line, while the original stream can continue filling the reveal buffer.

The Linux release launcher supplies paths to Whisper CLI, its English model,
and eSpeak NG from the installed bundle. Environment variables can override
these paths. See [voice setup](editor-guide.md#local-voice-input).

## Thread boundaries and disposal

| Boundary | Responsibility |
| --- | --- |
| JavaFX application thread | Update controls, publish observable state, apply current results |
| File and directory workers | Run disk operations and directory discovery |
| Search and rendering workers | Search paths, tokenize text, or render Markdown independently of the UI |
| Terminal and Herdr workers | Manage processes, I/O, and session persistence |
| Account background work | Run the OIDC flow, exchange the code, and verify the ID token |

Owners detach listeners, cancel pending work, and close their workers during
disposal. File operations, search, and rendering check that results still belong
to the current request before updating the UI.

Keep validation in file services, document state in sessions, command wiring in
`EditorApp` and `EditorShortcuts`, and visual rules in the relevant stylesheets.
See [testing](testing.md) for disk, highlighting, and headless JavaFX checks.
