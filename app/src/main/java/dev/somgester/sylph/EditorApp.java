package dev.somgester.sylph;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.eclipse.lsp4j.Location;
import org.fxmisc.richtext.CodeArea;

public class EditorApp extends Application {

    private EditorSession session;

    // Workspace jobs must remain available when no document is open.
    private EditorSession workspaceSession;

    private AutoSaveController autoSave;

    private BorderPane root;

    private SettingsPage settingsPage;

    private AccountPage accountPage;

    private AccountController account;

    private final WorkModeCredentials workModeCredentials = new WorkModeCredentials();

    private final String workModeEndpoint = System.getenv("SYLPH_WORK_MODE_URL");

    private ManagedWorkMode workModeServer;

    private boolean manageWorkMode;

    private LanguageServerManager languageServers;

    private LanguageServerSettings serverSettings;

    private CodeArea editor;

    private EditorView editorView;

    private Sidebar sidebar;

    private Button sidebarButton;

    private Label status;

    private Stage stage;

    private boolean toolPageVisible;

    private AppSettings settings;

    private List<EditorDocument> documents;

    private EditorDocument document;

    private EditorDocument openingDocument;

    private EditorChrome chrome;

    private Label language;

    private final BooleanProperty foregroundAction = new SimpleBooleanProperty();

    private final ChangeListener<String> statusListener = (observable, previous, message) -> status.setText(message);

    private TerminalWorkspace terminals;

    private CommandPalette palette;

    private RecentFiles recentFiles = new RecentFiles();

    private ChangeListener<Boolean> themeListener;

    private LocalUpdateMonitor localUpdates;

    private Alert localUpdateNotice;

    private HerdrTabTracker herdrTabs;

    private KiroSessionCapture kiroCapture;

    private final String captureInstanceId = java.util.UUID.randomUUID().toString();

    private final class FileAction implements AutoCloseable {

        private final List<AutoSaveController.Suspension> suspensions = documents.stream()
                .map(item -> item.autoSave.suspend()).toList();

        private boolean finished;

        void run(Runnable next) {
            try {
                next.run();
            } catch (RuntimeException | Error ex) {
                close();
                throw ex;
            }
        }

        void finishWith(Runnable next) {
            try {
                next.run();
            } finally {
                close();
            }
        }

        @Override
        public void close() {
            if (!finished) {
                finished = true;
                foregroundAction.set(false);
                chrome.setFileActionInProgress(false);
                suspensions.forEach(AutoSaveController.Suspension::close);
            }
        }
    }

    @Override
    public void init() {
        String launcher = System.getProperty(ManagedWorkMode.LAUNCHER_PROPERTY);
        manageWorkMode = launcher != null && (workModeEndpoint == null || workModeEndpoint.isBlank());
        if (manageWorkMode) {
            try {
                workModeServer = ManagedWorkMode.start(Path.of(launcher));
            } catch (IOException | InvalidPathException ignored) {
                // Work Mode can still show offline examples, and guest editing remains available.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void start(Stage primaryStage) {
        recentFiles = new RecentFiles(RecentFiles.preferencesStore());
        createScene(primaryStage, new AppSettings(AppSettings.preferencesStore()),
                new LanguageServerSettings(LanguageServerSettings.preferencesStore()));
        openStartup(getParameters().getRaw());
        primaryStage.show();
        if (settings.spokenGreetingProperty().get() && root.getCenter() instanceof StartupModePage startup) {
            startup.playGreeting(LocalTextToSpeech.configured());
        }
        String updateRoot = System.getenv("SYLPH_UPDATE_ROOT");
        if (updateRoot != null && !updateRoot.isBlank()) {
            localUpdates = new LocalUpdateMonitor(Path.of(updateRoot),
                    () -> Platform.runLater(this::showLocalUpdateNotice));
            localUpdates.start();
        }
    }

    void openStartup(List<String> arguments) {
        if (arguments.isEmpty()) {
            showToolPage(new StartupModePage(this::showEditor, this::showWorkMode, LocalSpeechToText.configured(true)));
            return;
        }
        if (arguments.size() != 1) {
            status.setText("Pass one folder path to open a workspace.");
            return;
        }
        String folder = arguments.getFirst();
        try {
            Path directory = Path.of(folder).toRealPath();
            if (Files.isDirectory(directory)) {
                openFolder(directory, sidebar, status);
                return;
            }
        } catch (IOException | InvalidPathException | SecurityException invalid) {
            status.setText("Could not open folder: " + folder);
            return;
        }
        status.setText("Could not open folder: " + folder);
    }

    private void showLocalUpdateNotice() {
        if (localUpdates == null || !stage.isShowing()) {
            return;
        }
        localUpdateNotice = LocalUpdateNotice.create(stage, () -> localUpdateNotice = null);
        localUpdateNotice.show();
    }

    Scene createScene(Stage primaryStage, AppSettings settings) {
        return createScene(primaryStage, settings, new LanguageServerSettings(LanguageServerSettings.memoryStore()));
    }

    Scene createScene(Stage primaryStage, AppSettings settings, LanguageServerSettings servers) {
        stage = primaryStage;
        this.settings = settings;
        serverSettings = servers;
        languageServers = new LanguageServerManager(servers);
        documents = new ArrayList<>();
        document = null;
        workspaceSession = new EditorSession(new EditorFileService());
        session = workspaceSession;
        autoSave = null;
        root = new BorderPane();
        root.setId("root");
        sidebar = new Sidebar();
        sidebar.setOnOpenFile(this::openFile);
        sidebar.setOnWorkspaceAction(this::workspaceAction);
        // Foreground file operations block navigation; background autosaves must not dim the sidebar.
        sidebar.getTreeView().disableProperty().bind(session.editingBlockedProperty().or(foregroundAction));
        status = new Label("Ready");
        status.setId("status");
        status.setPadding(new Insets(8, 14, 8, 14));
        status.setMaxWidth(Double.MAX_VALUE);
        Tooltip statusTooltip = new Tooltip();
        statusTooltip.textProperty().bind(status.textProperty());
        status.setTooltip(statusTooltip);
        session.statusProperty().addListener(statusListener);
        root.setLeft(sidebar);
        editorView = null;
        editor = null;
        chrome = new EditorChrome(null, settings, null, this::executeCommand);
        chrome.kiroButton().setOnAction(event -> openKiroTerminal());
        chrome.kiroSessionsButton().setOnAction(event -> palette.showKiroSessions());
        sidebarButton = chrome.sidebarButton();
        root.setTop(chrome);
        terminals = new TerminalWorkspace(this::createTerminal, this::focusEditor,
                tab -> documents.stream().filter(item -> item.tab == tab).findFirst().ifPresent(this::activateDocument),
                () -> !foregroundAction.get() && documents.stream()
                        .noneMatch(item -> item.session.editingBlockedProperty().get()),
                this::closeTabs, this::newFile);
        terminals.setHerdrLifecycle(tab -> herdrTabTracker().opened(tab),
                id -> herdrTabTracker().selected(id), id -> herdrTabTracker().removed(id));
        root.setCenter(terminals);
        language = new Label();
        language.setId("document-language");
        language.setTooltip(new Tooltip("Language detected from file name"));
        BorderPane statusBar = new BorderPane();
        statusBar.setId("status-bar");
        statusBar.setCenter(status);
        statusBar.setRight(language);
        root.setBottom(statusBar);
        var showChrome = terminals.expandedTerminalProperty().isNull();
        chrome.visibleProperty().bind(showChrome);
        chrome.managedProperty().bind(showChrome);
        statusBar.visibleProperty().bind(showChrome);
        statusBar.managedProperty().bind(showChrome);
        terminals.expandedTerminalProperty().addListener((observable, previous, expanded) ->
                root.setLeft(expanded == null && !toolPageVisible ? sidebar : null));
        settingsPage = new SettingsPage(settings, autoSave, this::showEditor, servers, languageServers,
                herdrCliProfile());
        if (account == null) {
            account = AccountController.environment(uri -> getHostServices().showDocument(uri.toString()), () -> {
                if (stage.isShowing()) {
                    stage.setIconified(false);
                    stage.toFront();
                    stage.requestFocus();
                }
            });
        }
        accountPage = new AccountPage(account, this::showEditor, workModeCredentials,
                manageWorkMode ? managedStream(WorkModeCredentials.Provider.BIFROST)
                        : WorkModeStream.configured(workModeEndpoint), manageWorkMode);
        chrome.accountMenu().connect(account);
        Scene scene = new Scene(root, 1100, 700);
        stage.setScene(scene);
        stage.getIcons().setAll(AppIcon.windowIcon());
        stage.setMinWidth(640);
        stage.setMinHeight(420);
        stage.setTitle("Sylph");
        themeListener = (observable, oldValue, dark) -> applyTheme(scene, dark);
        settings.darkThemeProperty().addListener(themeListener);
        palette = new CommandPalette(root, sidebar::getRootDirectory, recentFiles::files, this::openFile,
            this::executeCommand, this::commandEnabled, this::loadKiroSessions, this::resumeKiroSession,
            this::renameKiroSession);
        EditorShortcuts.install(scene, this::executeCommand,
                command -> command != EditorShortcuts.Command.PREVIEW
                        || !TerminalView.ownsFocus(scene));
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (!palette.isVisible() && toolPageVisible && event.getCode() == KeyCode.ESCAPE) {
                if (!(root.getCenter() instanceof WorkModePage preview) || !preview.dismissExplanation()) {
                    showEditor();
                }
                event.consume();
            }
        });
        stage.setOnCloseRequest(event -> {
            event.consume();
            FileAction action = beginFileAction();
            if (action == null) {
                status.setText("Please wait for the file operation to finish.");
            } else {
                action.run(() -> afterUnsavedChecks(List.copyOf(documents), 0, () -> action.finishWith(() -> {
                    closeResources();
                    stage.hide();
                }), action));
            }
        });
        applyTheme(scene, settings.darkThemeProperty().get());
        return scene;
    }

    private void toggleSettings() {
        if (toolPageVisible && root.getCenter() == settingsPage) {
            showEditor();
        } else {
            showToolPage(settingsPage);
        }
    }

    private void showAccount() {
        showToolPage(accountPage);
    }

    private void showWorkMode() {
        if (manageWorkMode) {
            showToolPage(WorkModePage.forInstalledServer(this::showEditor,
                    managedStream(workModeCredentials.activeProvider()), workModeCredentials));
        } else {
            showToolPage(new WorkModePage(this::showEditor, workModeEndpoint, workModeCredentials));
        }
    }

    private WorkModeStream managedStream(WorkModeCredentials.Provider provider) {
        return workModeServer == null || provider == null ? null : workModeServer.stream(provider);
    }

    private void showToolPage(Node page) {
        closeToolPage();
        terminals.restoreTerminal();
        toolPageVisible = true;
        if (document != null) {
            document.setActive(false);
        }
        root.setLeft(null);
        root.setCenter(page);
        sidebarButton.setDisable(true);
        page.requestFocus();
    }

    private void closeToolPage() {
        if (root != null && root.getCenter() instanceof WorkModePage preview) {
            preview.close();
        } else if (root != null && root.getCenter() instanceof PlanModePage plan) {
            plan.close();
        } else if (root != null && root.getCenter() instanceof StartupModePage startup) {
            startup.close();
        }
    }

    private void showEditor() {
        closeToolPage();
        terminals.restoreTerminal();
        toolPageVisible = false;
        root.setLeft(sidebar);
        showDocument();
        if (terminals != null) {
            terminals.selectDocument();
        }
        sidebarButton.setDisable(false);
        focusEditor();
    }

    private void focusEditor() {
        if (editor != null) {
            editor.requestFocus();
        }
    }

    private void toggleMarkdownPreview() {
        if (document == null) {
            return;
        }
        showEditor();
        document.togglePreview();
    }

    private void showDocument() {
        root.setCenter(terminals);
        if (document != null) {
            document.setActive(!toolPageVisible);
        }
    }

    private void newFile() {
        newDocument(null, "");
    }

    private void newDocument(Path suggestedName, String initialText) {
        FileAction action = beginFileAction();
        if (action != null) {
            action.run(() -> action.finishWith(() -> {
                EditorDocument created = createDocument(suggestedName, initialText);
                documents.add(created);
                terminals.addDocument(created.tab);
                showEditor();
            }));
        }
    }

    private EditorDocument createDocument() {
        return createDocument(null, "");
    }

    private EditorDocument createDocument(Path suggestedName, String initialText) {
        EditorDocument item = new EditorDocument(settings, suggestedName, initialText);
        languageServers.watch(item);
        item.view.installContextMenu(this::toggleMarkdownPreview);
        item.view.setOnDefinition(this::openDefinition);
        item.tab.setOnCloseRequest(event -> {
            event.consume();
            closeDocument(item);
        });
        return item;
    }

    private void activateDocument(EditorDocument next) {
        if (next == document) {
            return;
        }
        if (document != null) {
            document.setActive(false);
        }
        session.statusProperty().removeListener(statusListener);
        document = next;
        session = next == null ? workspaceSession : next.session;
        autoSave = next == null ? null : next.autoSave;
        editorView = next == null ? null : next.view;
        editor = editorView == null ? null : editorView.area();
        chrome.setDocument(next == null ? null : session, editorView);
        settingsPage.setAutoSave(autoSave);
        sidebar.getTreeView().disableProperty().unbind();
        sidebar.getTreeView().disableProperty().bind(session.editingBlockedProperty().or(foregroundAction));
        status.setText(next == null ? "Ready" : session.statusProperty().get());
        session.statusProperty().addListener(statusListener);
        language.textProperty().unbind();
        stage.titleProperty().unbind();
        if (next == null) {
            language.setText("");
            stage.setTitle("Sylph");
            return;
        }
        language.textProperty().bind(session.languageProperty().map(EditorLanguage::displayName));
        EditorSession selected = session;
        stage.titleProperty().bind(Bindings.createStringBinding(
                () -> (selected.dirtyProperty().get() ? "* " : "") + selected.displayName() + " — Sylph",
                selected.pathProperty(), selected.dirtyProperty()));
        next.setActive(!toolPageVisible);
    }

    private void closeDocument(EditorDocument item) {
        closeTabs(List.of(item.tab));
    }

    private void closeTabs(List<Tab> tabs) {
        List<Tab> closing = tabs.stream().filter(terminals.tabs()::contains).toList();
        if (closing.isEmpty()) {
            return;
        }
        List<EditorDocument> affected = documents.stream().filter(item -> closing.contains(item.tab)).toList();
        FileAction action = beginFileAction();
        if (action != null) {
            action.run(() -> afterUnsavedChecks(affected, 0, () -> action.finishWith(() -> {
                removeDocuments(affected);
                terminals.removeTabs(closing);
            }), action));
        } else {
            status.setText("Please wait for the file operation to finish.");
        }
    }

    private void removeDocuments(List<EditorDocument> removed) {
        for (EditorDocument item : removed) {
            documents.remove(item);
            terminals.removeDocument(item.tab);
            item.close();
        }
        if (documents.isEmpty()) {
            activateDocument(null);
        } else if (removed.contains(document)) {
            terminals.selectDocument(documents.getLast().tab);
        }
        showEditor();
    }

    private void afterUnsavedChecks(List<EditorDocument> items, int index, Runnable next, FileAction action) {
        if (index == items.size()) {
            next.run();
        } else {
            EditorDocument item = items.get(index);
            Runnable remaining = () -> afterUnsavedChecks(items, index + 1, next, action);
            if (item.session.dirtyProperty().get()) {
                terminals.selectDocument(item.tab);
                afterUnsavedCheck(remaining, action);
            } else {
                remaining.run();
            }
        }
    }

    private void executeCommand(EditorShortcuts.Command command) {
        if (command != EditorShortcuts.Command.PALETTE && command != EditorShortcuts.Command.QUICK_OPEN) {
            palette.hide();
        }
        switch (command) {
            case PALETTE -> palette.show(true);
            case QUICK_OPEN -> palette.show(false);
            case RELOAD -> reloadWindow();
            case NEW_FILE -> newFile();
            case OPEN_FILE -> openFileDialog();
            case OPEN_FOLDER -> openFolderDialog(stage, sidebar, status);
            case SAVE -> saveDocument(false, () -> { });
            case SAVE_AS -> saveDocument(true, () -> { });
            case SIDEBAR -> {
                if (!toolPageVisible) {
                    sidebar.toggleCollapsed();
                }
            }
            case TERMINAL_PANEL -> openTerminal(false);
            case TERMINAL_EDITOR -> openTerminal(true);
            case SETTINGS -> toggleSettings();
            case ACCOUNT -> showAccount();
            case WORK_MODE -> showWorkMode();
            case PLAN_MODE -> {
                Path workspace = sidebar.getRootDirectory();
                WorkModeStream stream = manageWorkMode ? managedStream(workModeCredentials.activeProvider())
                        : WorkModeStream.configured(workModeEndpoint);
                var provider = stream == null ? null : stream.localProvider();
                showToolPage(new PlanModePage(this::showEditor, workspace, new PlanModeWebSearch(),
                        uri -> getHostServices().showDocument(uri.toString()), LocalSpeechToText.configured(),
                        LocalTextToSpeech.configured(), stream, workModeCredentials.current(provider),
                        text -> newDocument(Path.of("plan.md"), text)));
            }
            case PREVIEW -> toggleMarkdownPreview();
            case AUTOSAVE -> settings.autoSaveProperty().set(!settings.autoSaveProperty().get());
            default -> throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    private void openTerminal(boolean inEditor) {
        if (!inEditor && terminals.hasPanelTerminals()) {
            if (toolPageVisible) {
                showEditor();
            }
            terminals.togglePanel();
            return;
        }
        Path herdrCli = herdrCliExecutable();
        TerminalChooser.Choice choice = herdrCli == null ? TerminalChooser.Choice.SHELL
                : TerminalChooser.choose(stage, inEditor);
        if (choice == TerminalChooser.Choice.CANCEL) {
            return;
        }
        if (toolPageVisible) {
            showEditor();
        }
        Path directory = terminalDirectory();
        if (choice == TerminalChooser.Choice.HERDR_CLI) {
            openLastHerdrTab(herdrCli, directory, inEditor);
        } else {
            terminals.open(directory, inEditor);
        }
    }

    void openLastHerdrTab(Path executable, Path directory, boolean inEditor) {
        TerminalWorkspace target = terminals;
        herdrTabTracker().savedFor(directory).whenComplete((matches, failure) -> Platform.runLater(() -> {
            if (terminals != target || target.isClosed()) {
                return;
            }
            if (failure != null) {
                status.setText("Could not read saved Herdr sessions.");
                return;
            }
            try {
                if (matches.isEmpty()) {
                    openHerdrTab(executable, herdrDescriptor(directory, inEditor, null));
                    return;
                }
                var selected = matches.getLast();
                openOtherHerdrTabs(executable, target, matches);
                if (!target.hasHerdrSession(selected.herdrSessionId())) {
                    openHerdrTab(executable, herdrDescriptor(directory, inEditor, selected));
                }
                target.selectHerdrSession(selected.herdrSessionId());
            } catch (IOException | SecurityException error) {
                status.setText("Could not prepare the Herdr session: " + error.getMessage());
            }
        }));
    }

    private void openOtherHerdrTabs(Path executable, TerminalWorkspace target, List<HerdrSessionStore.Tab> matches)
            throws IOException {
        for (int index = 0; index + 1 < matches.size(); index++) {
            var tab = matches.get(index);
            if (!target.hasHerdrSession(tab.herdrSessionId())) {
                openHerdrTab(executable, tab);
            }
        }
    }

    private HerdrSessionStore.Tab herdrDescriptor(Path directory, boolean inEditor, HerdrSessionStore.Tab saved) {
        return saved == null
                ? new HerdrSessionStore.Tab(HerdrSessionStore.newSessionId(), null, directory.toAbsolutePath(),
                        inEditor, settings.herdrThemeProperty().get())
                : new HerdrSessionStore.Tab(saved.herdrSessionId(), saved.kiroSessionId(),
                        directory.toAbsolutePath(), inEditor, saved.theme(), saved.paneSessions());
    }

    private KiroSessionCapture herdrCapture() throws IOException {
        if (kiroCapture == null) {
            kiroCapture = new KiroSessionCapture(captureDirectory().resolve(captureInstanceId + ".json"),
                    herdrTabTracker()::captured, this::attachHerdrFromShell);
        }
        return kiroCapture;
    }

    private Path captureDirectory() {
        return herdrSessionFile().toAbsolutePath().getParent().resolve("kiro-capture");
    }

    private Map<String, String> herdrEnvironment(HerdrSessionStore.Tab descriptor) throws IOException {
        var environment = new java.util.HashMap<>(descriptor.theme().environment(herdrCliProfile(), System.getenv()));
        environment.remove("HERDR_SESSION");
        environment.remove("HERDR_SOCKET_PATH");
        environment.remove("HERDR_CLIENT_SOCKET_PATH");
        environment.remove("HERDR_ENV");
        // Herdr's Codex hook rejects a SessionStart that inherits a different thread ID.
        environment.remove("CODEX_THREAD_ID");
        Path launcher = herdrShellLauncher();
        if (launcher != null && Files.isExecutable(launcher.resolve("kiro-cli"))
                && TerminalSession.findOnPath("python3", environment.get("PATH"), System.getProperty("os.name"))
                        != null) {
            environment.put("SYLPH_REAL_HERDR", herdrCliExecutable().toString());
            configureHerdrLaunchers(environment, launcher);
        }
        environment.putAll(herdrCapture().sessionEnvironment(captureDirectory(), descriptor.herdrSessionId()));
        environment.put("SYLPH_HERDR_SESSION_ID", descriptor.herdrSessionId());
        return environment;
    }

    private void openHerdrTab(Path executable, HerdrSessionStore.Tab saved) throws IOException {
        var environment = herdrEnvironment(saved);
        terminals.discardExitedHerdrTab(saved.herdrSessionId());
        terminals.open(saved.directory(), saved.inEditor(), "Herdr CLI", folder -> {
            var view = new TerminalView(new TerminalSession(folder,
                    List.of(executable.toString(), "--session", saved.herdrSessionId()), environment),
                    settings, saved);
            resumeKiroInHerdr(executable, saved, environment, view);
            return view;
        }, () -> {
            try {
                openHerdrTab(executable, new HerdrSessionStore.Tab(HerdrSessionStore.newSessionId(), null,
                        saved.directory(), saved.inEditor(), saved.theme()));
            } catch (IOException | SecurityException error) {
                status.setText("Could not duplicate the Herdr session: " + error.getMessage());
            }
        });
    }

    private void resumeKiroInHerdr(Path executable, HerdrSessionStore.Tab saved, Map<String, String> environment,
            TerminalView view) {
        HerdrKiroResume.restore(executable, saved, environment, view.session().completion(),
                message -> Platform.runLater(() -> status.setText(message)));
    }

    private CompletableFuture<KiroSessionCapture.Attachment> attachHerdrFromShell(String instance, Path directory) {
        var result = new CompletableFuture<KiroSessionCapture.Attachment>();
        Platform.runLater(() -> {
            TerminalWorkspace target = terminals;
            TerminalView view = target.terminal(instance);
            if (view == null || target.isClosed() || view.session().completion().isDone()) {
                result.complete(null);
                return;
            }
            herdrTabTracker().savedFor(directory).whenComplete((matches, failure) -> Platform.runLater(() -> {
                if (failure != null) {
                    result.completeExceptionally(failure);
                } else if (result.isDone() || terminals != target || target.terminal(instance) != view) {
                    result.complete(null);
                } else {
                    attachHerdrFromShell(target, view, directory, matches, result);
                }
            }));
        });
        return result;
    }

    private void attachHerdrFromShell(TerminalWorkspace target, TerminalView view, Path directory,
            List<HerdrSessionStore.Tab> matches, CompletableFuture<KiroSessionCapture.Attachment> result) {
        try {
            Path executable = herdrCliExecutable();
            if (executable == null || !Files.isDirectory(directory)) {
                result.complete(null);
                return;
            }
            openOtherHerdrTabs(executable, target, matches);
            var descriptor = herdrDescriptor(directory, target.inEditor(view),
                    matches.isEmpty() ? null : matches.getLast());
            if (target.hasHerdrSession(descriptor.herdrSessionId()) && (view.herdrSession() == null
                    || !view.herdrSession().herdrSessionId().equals(descriptor.herdrSessionId()))) {
                showEditor();
                target.selectHerdrSession(descriptor.herdrSessionId());
                result.complete(null);
                return;
            }
            var environment = herdrEnvironment(descriptor);
            target.discardExitedHerdrTab(descriptor.herdrSessionId());
            view.setHerdrSession(descriptor);
            target.selectHerdrSession(descriptor.herdrSessionId());
            resumeKiroInHerdr(executable, descriptor, environment, view);
            result.complete(new KiroSessionCapture.Attachment(descriptor.herdrSessionId(), Map.of(
                    "SYLPH_KIRO_CAPTURE_FILE", environment.get("SYLPH_KIRO_CAPTURE_FILE"),
                    "HERDR_CONFIG_PATH", environment.getOrDefault("HERDR_CONFIG_PATH", ""),
                    "XDG_CONFIG_HOME", environment.getOrDefault("XDG_CONFIG_HOME", ""),
                    "XDG_STATE_HOME", environment.getOrDefault("XDG_STATE_HOME", ""))));
        } catch (IOException | RuntimeException failure) {
            result.completeExceptionally(failure);
        }
    }

    private void openKiroTerminal() {
        if (toolPageVisible) {
            showEditor();
        }
        TerminalView terminal = terminals.open(terminalDirectory(), true);
        if (terminal != null) {
            terminal.session().send("kiro-cli\r");
        }
    }

    KiroSessions.Listing loadKiroSessions() throws IOException, InterruptedException {
        return new KiroSessions().list();
    }

    private void resumeKiroSession(KiroSessions.Session saved) {
        if (toolPageVisible) {
            showEditor();
        }
        TerminalView terminal = terminals.open(saved.directory(), true);
        if (terminal != null) {
            terminal.session().send(saved.resumeCommand());
        }
    }

    private void renameKiroSession(KiroSessions.Session session) {
        TextInputDialog prompt = new TextInputDialog(session.title());
        prompt.setTitle("Rename Kiro Session");
        prompt.setHeaderText("Choose a name for this session");
        prompt.setContentText("Name:");
        prompt.showAndWait().ifPresent(name -> {
            try {
                new KiroSessions().rename(session, name);
                palette.showKiroSessions();
            } catch (IOException failure) {
                showFileError(failure);
            }
        });
    }

    private Path terminalDirectory() {
        Path directory = sidebar.getRootDirectory();
        if (directory == null) {
            Path file = session.pathProperty().get();
            directory = file == null ? Path.of(System.getProperty("user.dir")) : file.getParent();
        }
        return directory;
    }

    CodeArea activeEditor() {
        return editor;
    }

    TerminalView createTerminal(Path directory) {
        return createTerminal(directory, System.getenv());
    }

    TerminalView createTerminal(Path directory, Map<String, String> inherited) {
        Path executable = herdrCliExecutable();
        Path launcher = herdrShellLauncher();
        String os = System.getProperty("os.name");
        if (executable != null && launcher != null && Files.isExecutable(launcher.resolve("herdr"))
                && TerminalSession.findOnPath("python3", inherited.get("PATH"), os) != null) {
            try {
                var environment = new java.util.HashMap<>(inherited);
                environment.keySet().removeAll(List.of("SYLPH_HERDR_SESSION_ID", "HERDR_ENV",
                        "HERDR_SESSION", "HERDR_SOCKET_PATH", "HERDR_CLIENT_SOCKET_PATH"));
                environment.putAll(herdrCapture().environment());
                environment.put("SYLPH_REAL_HERDR", executable.toString());
                List<String> shell = TerminalSession.shell(environment, os);
                configureHerdrLaunchers(environment, launcher);
                return new TerminalView(new TerminalSession(directory, shell, environment), settings);
            } catch (IOException failure) {
                status.setText("Could not enable Herdr resume in this shell.");
            }
        }
        return new TerminalView(new TerminalSession(directory, TerminalSession.shell(inherited, os), inherited),
                settings);
    }

    private static void configureHerdrLaunchers(Map<String, String> environment, Path launcher) {
        environment.put("SYLPH_HERDR_WRAPPER_DIR", launcher.toString());
        environment.put("PATH", launcher + File.pathSeparator + environment.get("PATH"));
        // Interactive Bash can put ~/.local/bin ahead of the wrappers while sourcing ~/.bashrc.
        for (String command : List.of("herdr", "kiro-cli", "codex")) {
            if (!Files.isExecutable(launcher.resolve(command))) {
                continue;
            }
            environment.putIfAbsent("BASH_FUNC_" + command + "%%",
                    "() { \"$SYLPH_HERDR_WRAPPER_DIR/" + command + "\" \"$@\"; }");
        }
    }

    Path herdrShellLauncher() {
        String launcher = System.getenv("SYLPH_HERDR_WRAPPER_DIR");
        if (launcher != null) {
            return Path.of(launcher);
        }
        try {
            Path location = Path.of(EditorApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path bundled = location.resolveSibling("herdr/herdr-shell");
            return Files.isDirectory(bundled) ? bundled : null;
        } catch (java.net.URISyntaxException invalid) {
            return null;
        }
    }

    Path herdrCliExecutable() {
        Path launcher = herdrShellLauncher();
        String inherited = System.getenv("SYLPH_HERDR_WRAPPER_DIR");
        return TerminalSession.findOnPath("herdr", System.getenv("PATH"), System.getProperty("os.name"),
                candidate -> (launcher == null || !HerdrSessionStore.sameDirectory(candidate,
                        launcher.toAbsolutePath().resolve("herdr")))
                        && (inherited == null || !HerdrSessionStore.sameDirectory(candidate,
                                Path.of(inherited).toAbsolutePath().resolve("herdr"))));
    }

    Path herdrCliProfile() {
        return Path.of(System.getProperty("user.home"), ".sylph", "herdr-cli");
    }

    Path herdrSessionFile() {
        String checkout = System.getenv("SYLPH_UPDATE_ROOT");
        Path root = checkout == null || checkout.isBlank() ? Path.of(System.getProperty("user.home"))
                : Path.of(checkout);
        return root.resolve(".sylph/last-session.json");
    }

    private HerdrTabTracker herdrTabTracker() {
        if (herdrTabs == null) {
            herdrTabs = new HerdrTabTracker(new HerdrSessionStore(herdrSessionFile()),
                    message -> Platform.runLater(() -> status.setText(message)));
        }
        return herdrTabs;
    }

    private boolean commandEnabled(EditorShortcuts.Command command) {
        return switch (command) {
            case SAVE, SAVE_AS -> document != null && fileActionsAvailable();
            case NEW_FILE, OPEN_FILE, OPEN_FOLDER, RELOAD -> fileActionsAvailable();
            case PREVIEW -> document != null && session.languageProperty().get() == EditorLanguage.MARKDOWN
                    && !session.busyProperty().get();
            case SIDEBAR -> !toolPageVisible;
            default -> true;
        };
    }

    void workspaceAction(Sidebar.WorkspaceAction command, Path selected) {
        Path workspace = sidebar.getRootDirectory();
        if (workspace == null || selected == null) {
            status.setText("Open a folder before changing workspace files.");
            return;
        }
        Path target = selected.toAbsolutePath().normalize();
        if (!target.startsWith(workspace) || command == Sidebar.WorkspaceAction.DELETE && target.equals(workspace)) {
            status.setText("Choose an entry inside the workspace; the workspace root is protected.");
            return;
        }
        FileAction action = beginFileAction();
        if (action == null) {
            status.setText("Please wait for the file operation to finish.");
            return;
        }
        action.run(() -> {
            if (command == Sidebar.WorkspaceAction.DELETE) {
                Runnable next = () -> deleteWorkspaceEntry(workspace, target, action);
                try {
                    afterUnsavedChecks(documentsUnder(target), 0, next, action);
                } catch (IOException error) {
                    action.finishWith(() -> showFileError(error));
                }
            } else {
                boolean folder = command == Sidebar.WorkspaceAction.NEW_FOLDER;
                Path directory = Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS) ? target : target.getParent();
                createWorkspaceEntry(workspace, directory, folder, action);
            }
        });
    }

    private List<EditorDocument> documentsUnder(Path target) throws IOException {
        List<EditorDocument> affected = new ArrayList<>();
        for (EditorDocument item : documents) {
            if (containsDocument(target, item.session.pathProperty().get())) {
                affected.add(item);
            }
        }
        return affected;
    }

    private boolean containsDocument(Path target, Path current) throws IOException {
        if (current == null || current.startsWith(target)) {
            return current != null;
        }
        // Resolve parent aliases without following the selected entry if it is itself a link.
        Path document = current.getParent().toRealPath().resolve(current.getFileName());
        Path entry = target.getParent().toRealPath().resolve(target.getFileName());
        return document.startsWith(entry);
    }

    private void createWorkspaceEntry(Path workspace, Path directory, boolean folder, FileAction action) {
        String name = chooseWorkspaceName(folder, directory);
        if (name == null) {
            action.close();
            return;
        }
        WorkspaceFileService files = new WorkspaceFileService();
        session.mutateWorkspace(folder ? "Creating folder…" : "Creating file…",
                () -> files.create(workspace, directory, name, folder), created -> action.run(() -> {
                    refreshWorkspace(directory, created);
                    if (folder) {
                        action.finishWith(() -> status.setText("Created folder  |  " + created.getFileName()));
                    } else {
                        loadFile(created, action);
                    }
                }), error -> action.finishWith(() -> showFileError(error)));
    }

    private void deleteWorkspaceEntry(Path workspace, Path target, FileAction action) {
        if (!confirmWorkspaceDelete(target)) {
            action.close();
            return;
        }
        final List<EditorDocument> deletingDocuments;
        try {
            // Save As may have changed the active path. Capture this before deletion removes it.
            deletingDocuments = documentsUnder(target);
        } catch (IOException error) {
            action.finishWith(() -> showFileError(error));
            return;
        }
        WorkspaceFileService files = new WorkspaceFileService();
        session.mutateWorkspace("Deleting  |  " + target.getFileName(), () -> files.delete(workspace, target),
                deleted -> action.finishWith(() -> {
                    if (!deletingDocuments.isEmpty()) {
                        removeDocuments(deletingDocuments);
                    }
                    recentFiles.removeUnder(deleted);
                    sidebar.forgetEntry(deleted);
                    refreshWorkspace(deleted.getParent(), deleted.getParent());
                    status.setText("Deleted  |  " + deleted.getFileName());
                }), error -> action.finishWith(() -> {
                    sidebar.forgetEntry(target);
                    refreshWorkspace(target.getParent(), target.getParent());
                    showFileError(error);
                }));
    }

    private void refreshWorkspace(Path directory, Path selected) {
        sidebar.refreshDirectory(directory, selected,
                error -> status.setText("Unable to refresh workspace  |  " + error.getMessage()));
    }

    String chooseWorkspaceName(boolean folder, Path directory) {
        TextInputDialog prompt = new TextInputDialog(folder ? "new-folder" : "untitled.txt");
        prompt.initOwner(stage);
        prompt.setTitle(folder ? "New Folder" : "New File");
        prompt.setHeaderText("Create in " + directory);
        prompt.setContentText("Name:");
        return prompt.showAndWait().orElse(null);
    }

    boolean confirmWorkspaceDelete(Path target) {
        Alert prompt = new Alert(Alert.AlertType.CONFIRMATION,
                "Delete " + target + "?\nFolders and all their contents will be permanently deleted. "
                        + "This cannot be undone.", ButtonType.YES, ButtonType.CANCEL);
        prompt.initOwner(stage);
        prompt.setTitle("Delete workspace entry");
        prompt.setHeaderText("Permanently delete this entry?");
        return prompt.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.YES;
    }

    private void reloadWindow() {
        FileAction action = beginFileAction();
        if (action == null) {
            status.setText("Please wait for the file operation to finish.");
            return;
        }
        EditorDocument selected = document;
        action.run(() -> afterUnsavedChecks(List.copyOf(documents), 0, () -> {
            Path file = selected == null ? null : selected.session.pathProperty().get();
            List<Path> files = documents.stream().map(item -> item.session.pathProperty().get())
                    .filter(Objects::nonNull).toList();
            Path directory = sidebar.getRootDirectory();
            double width = stage.getWidth();
            double height = stage.getHeight();
            action.close();
            closeResources(false);
            stage.titleProperty().unbind();
            toolPageVisible = false;
            terminals = null;
            createScene(stage, settings, serverSettings);
            stage.setWidth(width);
            stage.setHeight(height);
            if (directory != null) {
                openFolder(directory, sidebar, status);
            }
            restoreFiles(files, 0, file);
        }, action));
    }

    private void restoreFiles(List<Path> files, int index, Path active) {
        if (index == files.size()) {
            EditorDocument restored = active == null ? null : findDocument(active);
            if (restored != null) {
                terminals.selectDocument(restored.tab);
            }
            return;
        }
        FileAction action = beginFileAction();
        if (action != null) {
            action.run(() -> loadFile(files.get(index), action, () -> restoreFiles(files, index + 1, active)));
        }
    }

    private void openFileDialog() {
        FileAction action = beginFileAction();
        if (action == null) {
            return;
        }
        action.run(() -> {
            File file = chooseOpenFile();
            if (file != null) {
                loadFile(file.toPath(), action);
            } else {
                action.close();
            }
        });
    }

    private EditorDocument findDocument(Path file) {
        Path normalized = file.toAbsolutePath().normalize();
        return documents.stream().filter(item -> {
            Path path = item.session.pathProperty().get();
            if (path == null) {
                return false;
            }
            try {
                return normalized.equals(path) || Files.isSameFile(normalized, path);
            } catch (IOException error) {
                return normalized.equals(path);
            }
        }).findFirst().orElse(null);
    }

    void openDefinition(Location location) {
        final Path target;
        try {
            target = Path.of(java.net.URI.create(location.getUri()));
        } catch (IllegalArgumentException | java.nio.file.FileSystemNotFoundException error) {
            status.setText("Definition location is not a local file.");
            return;
        }
        FileAction action = beginFileAction();
        if (action != null) {
            action.run(() -> loadFile(target, action, () -> {
                EditorDocument opened = findDocument(target);
                if (opened != null && opened == document) {
                    var coordinates = new LspText(opened.view.area().getText());
                    if (coordinates.valid(location.getRange())) {
                        opened.view.area().selectRange(coordinates.offset(location.getRange().getStart()),
                                coordinates.offset(location.getRange().getEnd()));
                        opened.view.area().requestFollowCaret();
                    } else {
                        status.setText("Definition range is outside the target document.");
                    }
                }
            }));
        }
    }

    private void openFile(Path file) {
        FileAction action = beginFileAction();
        if (action != null) {
            action.run(() -> loadFile(file, action));
        }
    }

    private void loadFile(Path file, FileAction action) {
        loadFile(file, action, () -> { });
    }

    private void loadFile(Path file, FileAction action, Runnable afterOpened) {
        EditorDocument existing = findDocument(file);
        if (existing != null) {
            action.finishWith(() -> {
                terminals.selectDocument(existing.tab);
                recentFiles.record(existing.session.pathProperty().get());
                showEditor();
            });
            afterOpened.run();
            return;
        }
        boolean reuseBlank = documents.size() == 1 && session.pathProperty().get() == null
                && !session.dirtyProperty().get();
        EditorDocument opened = reuseBlank ? document : createDocument();
        openingDocument = opened;
        opened.session.open(file, () -> {
            openingDocument = null;
            action.finishWith(() -> {
                if (!reuseBlank) {
                    documents.add(opened);
                    terminals.addDocument(opened.tab);
                }
                recentFiles.record(opened.session.pathProperty().get());
                opened.view.documentOpened();
                showEditor();
            });
            afterOpened.run();
        }, error -> {
            action.finishWith(() -> {
                openingDocument = null;
                if (!reuseBlank) {
                    opened.close();
                }
                showFileError(error);
            });
            afterOpened.run();
        });
    }

    File chooseOpenFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open File");
        return chooser.showOpenDialog(stage);
    }

    private FileAction beginFileAction() {
        if (!fileActionsAvailable()) {
            return null;
        }
        FileAction action = new FileAction();
        foregroundAction.set(true);
        chrome.setFileActionInProgress(true);
        return action;
    }

    private boolean fileActionsAvailable() {
        return !foregroundAction.get() && !workspaceSession.busyProperty().get()
                && documents.stream().noneMatch(item -> item.session.busyProperty().get());
    }

    private void afterUnsavedCheck(Runnable next, FileAction action) {
        if (!session.dirtyProperty().get()) {
            next.run();
            return;
        }
        ButtonType save = new ButtonType("Save", ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType("Discard", ButtonBar.ButtonData.NO);
        Alert prompt = new Alert(Alert.AlertType.CONFIRMATION,
                "Save your changes before continuing?", save, discard, ButtonType.CANCEL);
        prompt.initOwner(stage);
        prompt.setTitle("Unsaved changes");
        Path path = session.pathProperty().get();
        prompt.setHeaderText("Unsaved changes: " + (path == null ? "Untitled" : path.getFileName()));
        if (path != null) {
            prompt.setContentText("Save your changes before continuing?\n" + path);
        }
        ButtonType choice = prompt.showAndWait().orElse(ButtonType.CANCEL);
        if (choice == save) {
            saveDocument(false, next, action);
        } else if (choice == discard) {
            next.run();
        } else {
            action.close();
        }
    }

    private void saveDocument(boolean saveAs, Runnable afterSave) {
        if (document == null) {
            return;
        }
        FileAction action = beginFileAction();
        if (action == null) {
            return;
        }
        action.run(() -> saveDocument(saveAs, () -> action.finishWith(afterSave), action));
    }

    private void saveDocument(boolean saveAs, Runnable afterSave, FileAction action) {
        Path destination = session.pathProperty().get();
        if (destination == null || saveAs) {
            File file = chooseSaveFile(destination);
            if (file == null) {
                action.close();
                return;
            }
            destination = file.toPath();
        }
        EditorDocument other = findDocument(destination);
        if (other != null && other != document) {
            action.finishWith(() -> showFileError(new IOException("This file is already open in another tab.")));
            return;
        }
        Path target = destination;
        Runnable onSaved = () -> action.run(() -> {
            recentFiles.record(session.pathProperty().get());
            afterSave.run();
        });
        Consumer<Throwable> onError = error -> action.run(() -> {
            if (error instanceof FileAlreadyExistsException) {
                Alert prompt = new Alert(Alert.AlertType.CONFIRMATION,
                        "Replace " + target + "?", ButtonType.YES, ButtonType.NO);
                prompt.initOwner(stage);
                prompt.setTitle("Replace existing file");
                prompt.setHeaderText("A file already exists at this location");
                if (prompt.showAndWait().orElse(ButtonType.NO) == ButtonType.YES) {
                    session.save(target, false, true, onSaved,
                            failure -> action.finishWith(() -> showFileError(failure)));
                } else {
                    action.close();
                }
            } else {
                action.finishWith(() -> showFileError(error));
            }
        });
        session.save(target, false, false, onSaved, onError);
    }

    File chooseSaveFile(Path destination) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save As");
        chooser.setInitialFileName(destination == null
                ? session.suggestedSaveName() : destination.getFileName().toString());
        return chooser.showSaveDialog(stage);
    }

    void showFileError(Throwable error) {
        Alert alert = new Alert(Alert.AlertType.ERROR,
                error.getMessage() == null ? "The file operation failed." : error.getMessage(), ButtonType.OK);
        alert.initOwner(stage);
        alert.setTitle("Sylph");
        alert.setHeaderText("Unable to complete the file action");
        alert.showAndWait();
    }

    @Override
    public void stop() {
        closeResources();
    }

    void closeResources() {
        closeResources(true);
    }

    private void closeResources(boolean closeAccount) {
        if (closeAccount) {
            workModeCredentials.clear();
        }
        closeToolPage();
        if (closeAccount && workModeServer != null) {
            workModeServer.close();
            workModeServer = null;
        }
        if (closeAccount && kiroCapture != null) {
            kiroCapture.close();
            try {
                Files.deleteIfExists(captureDirectory().resolve(captureInstanceId + ".json"));
            } catch (IOException ignored) {
                // This instance's path is never reused.
            }
            kiroCapture = null;
        }
        if (closeAccount && herdrTabs != null) {
            herdrTabs.close();
            herdrTabs = null;
        }
        if (closeAccount && localUpdates != null) {
            localUpdates.close();
            localUpdates = null;
        }
        if (localUpdateNotice != null) {
            localUpdateNotice.close();
        }
        if (languageServers != null) {
            languageServers.close();
        }
        if (terminals != null) {
            terminals.close();
        }
        if (sidebar != null) {
            sidebar.close();
        }
        if (palette != null) {
            palette.close();
        }
        if (settingsPage != null) {
            settingsPage.close();
        }
        if (accountPage != null) {
            accountPage.close();
        }
        if (chrome != null) {
            chrome.accountMenu().close();
        }
        if (closeAccount && account != null) {
            account.close();
            account = null;
        }
        if (settings != null && themeListener != null) {
            settings.darkThemeProperty().removeListener(themeListener);
        }
        if (openingDocument != null && !documents.contains(openingDocument)) {
            openingDocument.close();
            openingDocument = null;
        }
        if (documents != null) {
            documents.forEach(EditorDocument::close);
        }
        if (workspaceSession != null) {
            workspaceSession.close();
        }
    }

    private void openFolderDialog(Stage stage, Sidebar sidebar, Label status) {
        if (!fileActionsAvailable()) {
            status.setText("Please wait for the file operation to finish.");
            return;
        }
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Open Folder");
        try {
            Path current = sidebar.getRootDirectory();
            if (current != null && Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                chooser.setInitialDirectory(current.toFile());
            }
        } catch (IllegalArgumentException | SecurityException ex) {
            // Fall back to the default directory.
        }
        File selected = chooser.showDialog(stage);
        if (selected != null) {
            openFolder(selected.toPath(), sidebar, status);
            if (root.getCenter() instanceof StartupModePage) {
                showEditor();
            }
        }
    }

    void openFolder(Path directory, Sidebar sidebar, Label status) {
        sidebar.setRootDirectoryAsync(directory);
        if (languageServers != null) {
            languageServers.setWorkspace(directory);
        }
        Path normalized = directory.toAbsolutePath().normalize();
        Path fileName = normalized.getFileName();
        String name;
        if (fileName == null) {
            name = normalized.toString();
        } else {
            name = fileName.toString();
        }
        status.setText("Opened  |  " + name);
        status.setTooltip(new Tooltip(normalized.toString()));
    }

    private void applyTheme(Scene scene, boolean dark) {
        String stylesheet = dark ? "dark.css" : "light.css";
        var resource = getClass().getResource("/styles/" + stylesheet);
        if (resource == null) {
            throw new IllegalStateException("Missing theme stylesheet: " + stylesheet);
        }
        var settingsStyle = getClass().getResource("/styles/settings.css");
        if (settingsStyle == null) {
            throw new IllegalStateException("Missing settings stylesheet");
        }
        var shellStyle = getClass().getResource("/styles/shell.css");
        if (shellStyle == null) {
            throw new IllegalStateException("Missing shell stylesheet");
        }
        var editorStyle = getClass().getResource("/styles/editor.css");
        if (editorStyle == null) {
            throw new IllegalStateException("Missing editor stylesheet");
        }
        scene.getStylesheets().setAll(resource.toExternalForm(), settingsStyle.toExternalForm(),
                shellStyle.toExternalForm(), editorStyle.toExternalForm());
    }
}
