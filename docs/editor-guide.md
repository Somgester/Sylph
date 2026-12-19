# Editor guide

[Documentation index](README.md) · [Architecture](architecture.md)

## Files and folders

Open a file through the File menu, toolbar, or shortcut. Open a folder to populate the sidebar, then single-click a file or press Enter on its selected row to load it. Directories are listed before files, with names sorted without case sensitivity. The sidebar can be resized or collapsed. Selected entries use the active theme’s accent text and selection surface, including when focus returns to the editor.

Sylph starts with an empty editor and no document tabs. Double-click the empty editor or blank tab-bar space, choose File → New File, or press Mod+N to create an unsaved Untitled file. Double-clicking document text or an existing tab does not create a file. New files have no disk location until you confirm Save As.

Each different file opens in its own tab beside editor terminal tabs. Reopening a file selects its existing tab, preserving unsaved edits. Each tab keeps its text, selection, caret, undo/redo history, syntax state, and optional Markdown preview. A sole clean Untitled tab can be reused for the first file; a modified Untitled tab is retained. Failed or cancelled opens leave existing tabs intact.

Use a file tab's close button or right-click any tab for Close Tab and Close All Tabs. Close Tab targets the clicked tab, including inactive tabs. Close All Tabs checks every dirty document before removing any tabs, and also closes terminal tabs in both layouts. Dirty tabs offer Save, Discard, or Cancel. Cancelling a decision or save dialog, or a failed save, retains the tabs and unsaved content. Closing the last tab leaves the empty editor; no replacement Untitled tab is created. Save and Edit actions follow the selected file. Save As retains history and updates the tab name and language; overwriting a file already open in another tab is refused.

Files must be regular UTF-8 text files. Symbolic links, special files, invalid UTF-8, and unsupported control characters (including DEL) are rejected. Tabs and line breaks are accepted. There is currently no explicit 5 MiB limit: the complete file is read into memory, so large files still consume memory and processing time.

UTF-8 BOMs are preserved. Line endings are normalized to LF while editing; saves use the detected original convention. A file with mixed line endings is normalized to one convention on an edited save, rather than preserving each individual line ending.

## Canvas Preview

For the experimental read-only renderer, right-click the source editor and choose
**Show Canvas Preview**. Click or drag in the preview to navigate/select source text.
Hold a drag past any edge to scroll and extend the selection; release to stop.
The preview does not accept text edits. See [editor core](editor-core.md).

## Create and delete workspace entries

Open a folder to enable the sidebar's New File and New Folder buttons. Creation uses the selected directory, the parent of a selected file, or the workspace root when nothing is selected. Right-click a row for the same actions, or right-click empty sidebar space to create at the workspace root. Enter a single filename/folder name; nested paths, absolute paths, and existing names are refused.

New files are created empty and opened with the appropriate language and fresh undo history. New folders preserve the active document. New files open in their own tab, preserving existing unsaved documents. Directory listings refresh asynchronously while preserving other loaded/expanded nodes.

Right-click an entry and choose Delete, or press Delete with a non-root sidebar entry selected. Deletion always asks for confirmation and permanently removes the selected entry; folders include their contents. The opened workspace root is protected. Symbolic links are unlinked rather than followed, and actions through symbolic-link parent directories are refused. Deletion uses secure directory handles to prevent concurrent folder swaps from redirecting it outside the workspace. It is refused on filesystems without that support, or when any ancestor of the workspace path is a symbolic link.

Deleting files or folders checks every affected open tab, including inactive tabs and files opened through symbolic-link folder aliases, and offers Save/Discard/Cancel for unsaved edits. Autosave pauses through the decisions and operation. After successful deletion, affected tabs close and deleted paths leave recent-file history. Other tabs remain open; no replacement document is created. Cancelling or a failed operation retains editor text. Recursive deletion is not transactional: a filesystem failure can leave a partially deleted folder, and the refreshed sidebar shows the remaining entries.

## Save and autosave

Save writes to the current location; an unsaved file always opens Save As so you can choose its folder and name. Cancelling writes nothing and leaves the file without a location. Save As chooses another location for an existing file. Save is disabled when no document is open. Files changed externally are refused instead of silently overwritten: close and reopen its tab, or use Save As to retain your edits in another file. Existing-file saves require atomic replacement support from the filesystem. Errors leave the document available in the editor.

Settings provides dark/light themes, autosave on/off, and delays of **Immediately, 1, 2, 5, or 10 seconds**. Defaults are dark theme, autosave off, and a 2-second delay. Preferences persist through Java's user preferences store. If persistence fails, settings still apply to the current session and a status message explains the failure.

An untitled document needs its first manual save before autosave has a destination. Immediate mode queues a save without an intentional typing delay; disk work is still asynchronous. Edits made during a save remain dirty and can trigger the next save. Autosave continues for inactive document tabs. Background autosaves do not disable or dim the sidebar.

Autosave pauses throughout unsaved-change confirmations and associated file selection. Cancel releases the pause and restarts scheduling. Save failures pause autosave; save manually or toggle it off and on to retry. Discard is a decision about unsaved edits, not an undo of changes that were already saved before the prompt.

## Command palette and file search

The centered search entry shares the top row with the File/Edit/View menus and save actions. Click it or press Mod+P to search regular files beneath the opened folder. Queries match words in relative paths without case sensitivity; search skips `.git`, `.gradle`, and `node_modules`, does not follow symbolic links, and displays at most 200 matches. Narrow the query if results are capped. File search runs in the background and cancels superseded queries.

Opening file search with an empty query suggests up to 20 recently opened or manually saved files, newest first. Successful opens through the dialog, sidebar, or palette update this list; background autosaves do not reorder it. History persists in Java user preferences across app restarts and Reload Window. Missing files and symbolic-link entries are skipped in suggestions. Recent files can appear even without an opened folder; paths outside the current folder display in full. Typing searches matching recent files first, then the workspace, with duplicates removed and at most 200 total results.

Typing updates the existing result list without clearing it while a search is pending. A still-matching selection is retained when new results arrive. Enter and double-click wait for current-query results so an older suggestion cannot open the wrong file.

Matching query words are colored with the theme accent and bolded in both file and command results. Matching ignores case, supports multiple words and Unicode filenames, and keeps the original label text intact.

Press Mod+Shift+P, or start a query with `>`, to search application commands, including Reload Window. Use Up/Down to select, Enter or double-click to activate, and Esc or a click outside the panel to dismiss. Tab keeps focus within the panel. Commands unavailable in the current state are omitted.

To open a workspace file by name, press Mod+P and type `open read`.
In command mode (Mod+Shift+P), the same lookup is `>open read`.
Files whose names start with what you type appear as you type, regardless of
case. If several files match, choose a relative path before pressing Enter.
The lookup runs locally inside the opened workspace.

Reload Window rebuilds the scene and reopens the current folder and all open files with paths. Every dirty tab receives Save/Discard/Cancel protection, with autosave paused during the decision. Reload resets undo history, preview visibility, and sidebar presentation; theme and autosave preferences remain. Cancel retains the current scene and edits. The palette appears inside the existing window and follows both themes.

## Integrated terminal

Mod+Shift+Backtick toggles the bottom terminal panel; Mod+Backtick creates a terminal tab in the editor area. Select the document tab to return to the file. Tabs provide duplicate and close controls. New shells start in the opened workspace, falling back to the active file's parent or Sylph's working directory. Duplicate uses the same starting folder and starts an independent shell. See the [terminal guide](terminal.md) for clipboard keys, lifecycle, and platform details.

## Work Mode Preview

When Sylph starts without a workspace argument, choose **Manual editing** to
open the editor or **Work Mode** to open the prompt view. Press Enter to choose
Manual editing or Esc to dismiss the choice. Start with `sylph .` to open the
current workspace directly.

With local text-to-speech configured, Sylph reads the startup greeting once.
Choose a mode or select **Stop greeting** to stop playback.
For quiet starts, turn off **Speak the startup greeting** under **Settings → Voice**.
With local speech-to-text configured, Sylph listens once after the greeting.
When **Listening** appears, say “Work Mode” or “manual mode”, then pause.
Sylph opens the requested mode for a clear match. It waits up to seven seconds
for speech and limits the recording to 15 seconds. Choose a mode or press Esc
to cancel. Use **Talk** to retry or to start voice selection with the greeting
off.

Open **Work Mode Preview** from the command palette. Enter `Add 12 and 3` and
select **Run prompt**, or select **Play example** for a multiplication example.
The offline prompt preview accepts two whole numbers of up to nine digits each.
The code appears one line at a time. Use **Pause** and **Resume** to
control playback. Select a line marked with three dots to highlight it, open
its thought bubble, and pause playback. Select it again or press Esc to close
the bubble. With a bubble open, enter `What does this line do?` or
`Show an example` and click **Ask**. The offline preview uses the line's
explanation or a built-in example when available. Select **Resume** to dismiss
the bubble and play the next line. Choose
**Back to editor** to return to your open tab. The example runs offline and
leaves your document edits intact.

For a response from a configured provider, **Ask** sends the selected code
line and your question as a separate request to the same Work Mode endpoint.
The answer appears in the bubble while incoming code continues to buffer.
**Resume** continues the original reveal. **Play example** and the local
demo at `http://127.0.0.1:8765/work` use local follow-up answers.

### Local voice input

The Linux release includes Whisper CLI and an English speech model. In Work Mode,
click **Talk**, speak into the default microphone, then click **Stop**.
Recording stops after 30 seconds if you leave it running. Sylph transcribes
the audio locally and adds the text to your prompt for review. Click
**Run prompt** when you are ready to submit it.

On Linux, `./run.sh` also uses the voice files from an installed Sylph release.
To use different files, set `SYLPH_STT_EXECUTABLE` and
`SYLPH_STT_MODEL` to the absolute paths of your [whisper.cpp](https://github.com/ggml-org/whisper.cpp)
executable and local model. The same variables can override the release defaults.
If an override path is unusable, the launchers use the bundled file when
available.

### Local read-aloud

The Linux release includes eSpeak NG. Open a Work Mode thought bubble and
click **Read aloud** to hear its explanation. **Stop reading**, closing the
bubble, or leaving Work Mode stops playback.

Turn on **Speak explanations** to hear each explanation as its code line
appears. If code is already visible, Sylph starts with the open thought bubble
or the most recent explanation. Sylph speaks one sentence at a time and waits
before showing the next line. Incoming code can keep buffering. Pausing stops
the current speech. Resuming speaks explanations for newly revealed lines.

On Linux, `./run.sh` also uses the installed synthesizer. To use a different
executable, set `SYLPH_TTS_EXECUTABLE` to the absolute path of
[`espeak-ng`](https://github.com/espeak-ng/espeak-ng) before starting Sylph.

### Work Mode streaming endpoint

For provider-backed prompts, use **Effort** to choose Low, Medium, High, Max,
or Somgester. Somgester is the highest tier. Medium sends your prompt as
entered. Other levels add guidance about how much detail to cover.
Every level uses your Account Settings model by default.
The local Work Mode server’s provider routes receive the selected tier in an `effort`
field and add the guidance on the server. Custom endpoints receive it as part
of the prompt. Restart the local server after updating Sylph to use this field.

Set `SYLPH_WORK_MODE_URL` before launching Sylph to send **Run prompt** to a
compatible HTTPS or loopback HTTP endpoint. Sylph sends a JSON POST body,
for example `{"prompt":"Add 12 and 3"}`. **Play example**
still runs locally. With no endpoint configured, arithmetic prompts run locally too.

The endpoint returns HTTP 200 and newline-delimited JSON. Flush each event as it
becomes available. Line numbers start at 1 and increase by one. The explanation
field is optional. End the stream with a `done` event.

```jsonl
{"type":"line","line":1,"code":"int total = 12 + 3;","explanation":"Add the two numbers."}
{"type":"done"}
```

### Run the Work Mode server locally

The Work Mode server runs on the same machine as Sylph. It receives requests
over loopback and forwards provider-backed prompts to the selected provider.
You can run it locally without deploying a Sylph backend. The current Linux
bundle includes the server and a private Python runtime. Sylph starts the server
when it opens and stops it when it exits. Open Account Settings, set a provider
key and model, and click **Use for this session** to select that provider. For
Bifrost, also enter the gateway base URL. Without an active key, Work Mode
offers the offline preview.

The manual steps below are for source checkouts and custom backend setups.
Use Python 3.9 or newer for a source checkout. The Linux bundle also offers
`sylph --work-mode-server` for manually running the included server.

To try the local streaming demo, start the server from the checkout:

```sh
python3 scripts/work-mode-server.py
```

Before launching Sylph, set `SYLPH_WORK_MODE_URL` to the loopback route printed
by the server. For an installed release, use `sylph --work-mode-server` in place
of `python3 scripts/work-mode-server.py` in the examples below.

Enter any nonblank prompt in **Work Mode Preview**. The demo backend streams
two Java lines showing counts for the entered text. It listens on your machine
only and requires no provider credentials.

### Provider keys in Account settings

Open **Account settings → Work Mode API keys**, choose a provider, and enter
its API key and model ID. **Use for this session** applies the key to new Work
Mode requests. Sylph holds a separate key for each provider in memory.
**Clear key** removes the selected key. Closing Sylph clears all keys. In an
installed build, choose a provider with a saved key and click **Use for this
session** again to switch to it.

The manually started local server runs one provider per process. For example,
start it in OpenAI mode:

```sh
python3 scripts/work-mode-server.py --provider openai --port 8766
```

Set `SYLPH_WORK_MODE_URL` to the printed provider route before launching Sylph.
Use the same steps for `claude` and `gemini` with their corresponding
`--provider` options.

### Bifrost Gateway

The installed app generates its own local access token. When running the
server manually and entering the gateway base URL in Sylph, generate a token and
provide it through `SYLPH_WORK_MODE_ACCESS_TOKEN` to both the local server and
the editor. This token is separate from your gateway key. Start the server in
Bifrost mode:

```sh
python3 scripts/work-mode-server.py --provider bifrost
```

Set `SYLPH_WORK_MODE_URL` to the printed loopback route before launching Sylph.
In Account Settings, select **Bifrost Gateway** and enter your HTTPS gateway
base URL, a key that supports Bearer authentication, and the exact model ID or
alias. Sylph uses the Responses API and
appends `/responses` to the base URL if needed. The key and URL stay in memory
for the app session. Click **Use for this session**, then run a prompt in Work Mode.

If the server was started with `SYLPH_WORK_MODE_BIFROST_URL`, it uses that fixed
Responses endpoint. Account Settings shows its host. Leave the base URL blank
to use that endpoint. The host check uses no provider key or prompt.

Work Mode reports rejected gateway keys, denied access, and usage limits in the
prompt and follow-up views. It omits the gateway’s raw error response.

### Work Mode server options

To use a different model for Somgester, start the backend with
`--effort-model somgester=MODEL_ID` using a model ID for the selected provider.
Repeat `--effort-model` to configure other tiers. Follow-up questions and
requests without an effort field use the Account Settings model.

The backend handles four simultaneous responses by default. Set
`--max-active-requests` to change that limit. If all slots are in use, Work Mode
asks you to try again. A streamed response and its follow-up each need a slot.
Start the backend with `--log-usage` to write each valid request's provider,
effort, outcome, and duration to standard error. These records omit prompts,
generated text, model IDs, and credentials.

To require a local access token, set `SYLPH_WORK_MODE_ACCESS_TOKEN` to the same
random value in the environments that launch Sylph and the Python backend.
Sylph sends the token only to the supported loopback routes. Provider
API keys still come from Account Settings.

The server also has Claude and Gemini Developer API adapters. The startup line
prints the matching route for the selected provider. Sylph sends credentials
only to the matching loopback route, and the local server forwards the key for
that request. Provider accounts and API terms apply. The Gemini Developer API
has [age and use restrictions](https://aistudio.google.com/docs/terms#age-requirements).
The demo uses `/work` and requires no key.

## Plan Mode Preview

Open **Plan Mode Preview** from the command palette or press Mod+Alt+P.
Enter a feature goal and optional success criteria, then select **Draft plan**.
With [local voice input](#local-voice-input) configured, click **Talk** beside
the feature goal. Say the goal, then click **Stop**. Sylph transcribes it locally
and adds the text to the goal field. Review or edit it before drafting.
To add references, open **Sources**. With a workspace open, use **Find files**
to see up to eight matching paths. For example, search for `settings shortcut`
to find paths that contain both terms. Highlight the paths you want and click
**Add selected files**. Use **Add link** for an HTTP or HTTPS URL.
In the **Wikipedia** tab, enter a separate search and click **Search**.
Sylph sends those terms to English Wikipedia. Select a result to open it in
your browser or add its link to your sources.
**Draft plan** puts the chosen references in the editable draft.

Open **Feasibility** to record evidence, blockers, and open questions. For
example, note that Settings already lists commands, flag shortcuts the operating
system reserves, and decide how users should reset their shortcuts. The
on-screen guidance uses your notes to suggest what to resolve next. The review
and draft both work offline.

With a Work Mode provider configured, open **Feasibility** and select
**Review with AI**. The request sends the feature goal and success criteria
to that provider. Your notes, selected references, and workspace files stay
local. The feasibility panel shows the suggested risks and next step. Select
**Add review to draft** to put the review in its own section. Sylph creates a
draft if needed and keeps any edits in an existing draft.

**Draft plan** includes your feasibility notes. Edit the draft in place and
select **Copy plan** to keep it before returning to the editor.
Select **Open in editor** to move the draft into a new unsaved Markdown tab.
Use **Save** to choose where to write the file. The Save As dialog suggests
`plan.md`.
With [local read-aloud](#local-read-aloud) configured, select **Read aloud** to
hear the current draft. Use **Stop reading** to stop playback. Editing the
draft, switching to another Plan Mode panel, or leaving Plan Mode also stops it.

## Shortcuts

Use Ctrl on Linux/Windows and Cmd on macOS wherever `Mod` appears.

| Action | Shortcut |
| --- | --- |
| Search files | Mod+P |
| Command palette | Mod+Shift+P |
| Reload window | Mod+Alt+R |
| New unsaved file | Mod+N |
| Open file | Mod+O |
| Open folder | Mod+Shift+O |
| Open folder, alternate chord | Mod+K, then Mod+O within 1.5 seconds |
| Save | Mod+S |
| Save As | Mod+Shift+S |
| Toggle sidebar | Mod+B |
| Work Mode Preview | Mod+Alt+W |
| Plan Mode Preview | Mod+Alt+P |
| Settings | Mod+, |
| Toggle Markdown preview | Mod+Shift+V |
| Toggle terminal panel | Mod+Shift+Backtick |
| New terminal in editor | Mod+Backtick |
| Toggle autosave | Mod+Alt+S |

The editor also exposes undo, redo, cut, copy, paste, and select-all through its editing controls and menus. Application commands share the definitions in [EditorShortcuts.java](../app/src/main/java/dev/somgester/sylph/EditorShortcuts.java).

## Languages

| Language | Recognized extensions |
| --- | --- |
| C | `.c`, `.i` |
| C++ | `.cpp`, `.cc`, `.cxx`, `.c++`, `.h`, `.hpp`, `.hh`, `.hxx`, `.h++`, `.ii`, `.inl`, `.ipp`, `.tpp`, `.txx`, `.cppm`, `.ccm`, `.cxxm`, `.c++m`, `.ixx`, `.ino`, uppercase `.C` |
| Java | `.java` |
| JSON | `.json` |
| Python | `.py`, `.pyw`, `.pyi` |
| JavaScript | `.js`, `.mjs`, `.cjs` |
| JSX | `.jsx` |
| TypeScript | `.ts`, `.mts`, `.cts` |
| TSX | `.tsx` |
| Shell | `.sh`, `.bash`, `.zsh`, `.ksh`, `.zsh-theme` |
| Markdown preview | `.md`, `.markdown` |

Names are matched without case sensitivity except the conventional C/C++ distinction: `.c` is C and uppercase `.C` is C++. Shared `.h` headers default to C++; detection does not inspect their contents. Shell also recognizes `.bashrc`, `.bash_aliases`, `.bash_profile`, `.bash_login`, `.bash_logout`, `.profile`, `.envrc`, and dotted or undotted `zshrc`, `zshenv`, `zprofile`, `zlogin`, `zlogout`.

Other files remain editable as plain text. Detection uses the filename, not the shebang. Markdown has preview support but no TextMate source highlighting. Syntax colors do not run, compile, or type-check the source. C/C++ includes keyword/builtin-type, function, number, string, comment, and preprocessor highlighting; C++ also supports templates, raw strings, and its bundled macro grammar. Autocomplete and compiler integration are not implemented by these grammars.

## Markdown preview

Open a Markdown file and use Mod+Shift+V, View → Preview, or right-click the editor and choose Preview. The live preview sits alongside the source and follows the theme. Same-document edits and theme changes preserve its scroll position; another Markdown file resets it, and shorter content clamps the position.

The renderer supports CommonMark, tables, strikethrough, and allowed embedded HTML, including common headings, lists, tables, inline formatting, and details/summary. It sanitizes HTML before loading the page. Scripts, event handlers, arbitrary styles, frames, and resource-loading attributes are removed. Links display as inactive text, and images become alt-text placeholders. Preview is therefore not a general-purpose browser or an exact GitHub rendering.

Closing preview returns to the source without replacing its text or undo history. Opening a non-Markdown file closes preview.
