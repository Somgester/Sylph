package dev.somgester.sylph;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

final class PlanModeSources extends HBox {

    private static final int SOURCE_LIMIT = 8;

    private final ListView<String> chosen = new ListView<>();

    private final PlanModeWebSources web;

    private Task<PaletteFileSearch.Result> pending;

    PlanModeSources(Path workspace, PlanModeWebSearch webSearch, Consumer<URI> browse) {
        super(16);
        setId("plan-mode-sources");
        web = new PlanModeWebSources(webSearch, this::addReference, browse);
        TabPane search = new TabPane();
        search.setId("plan-mode-source-tabs");
        search.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        if (workspace != null) {
            search.getTabs().add(new Tab("Workspace", workspaceSearch(workspace)));
        }
        search.getTabs().add(new Tab("Wikipedia", web));
        HBox.setHgrow(search, Priority.ALWAYS);
        VBox references = references();
        HBox.setHgrow(references, Priority.ALWAYS);
        getChildren().addAll(search, references);
    }

    private VBox workspaceSearch(Path workspace) {
        TextField query = new TextField();
        query.setId("plan-mode-source-query");
        query.setAccessibleText("Workspace file search");
        query.setPromptText("settings shortcuts");
        Button search = new Button("Find files");
        search.setId("plan-mode-find-sources");
        search.disableProperty().bind(query.textProperty().map(String::isBlank));
        query.setOnAction(event -> search.fire());
        HBox.setHgrow(query, Priority.ALWAYS);

        ListView<String> matches = new ListView<>();
        matches.setId("plan-mode-source-matches");
        matches.setAccessibleText("Matching workspace paths");
        matches.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        matches.setPlaceholder(new Label("Search for workspace files"));
        VBox.setVgrow(matches, Priority.ALWAYS);
        Button add = new Button("Add selected files");
        add.setId("plan-mode-add-files");
        add.disableProperty().bind(Bindings.isEmpty(matches.getSelectionModel().getSelectedItems()));
        add.setOnAction(event -> matches.getSelectionModel().getSelectedItems().forEach(this::addReference));

        Label status = new Label();
        status.setId("plan-mode-source-status");
        status.setWrapText(true);
        status.managedProperty().bind(status.textProperty().isNotEmpty());
        search.setOnAction(event -> findPaths(workspace, query.getText().strip(), matches, status));
        return new VBox(8, new HBox(8, query, search), matches, add, status);
    }

    private VBox references() {
        chosen.setId("plan-mode-chosen-sources");
        chosen.setAccessibleText("Sources for the next draft");
        chosen.setPlaceholder(new Label("No sources added"));
        VBox.setVgrow(chosen, Priority.ALWAYS);

        TextField link = new TextField();
        link.setId("plan-mode-source-link");
        link.setAccessibleText("Source URL");
        link.setPromptText("https://example.com/docs");
        Button add = new Button("Add link");
        add.setId("plan-mode-add-link");
        add.disableProperty().bind(link.textProperty().map(String::isBlank));
        link.setOnAction(event -> add.fire());
        HBox.setHgrow(link, Priority.ALWAYS);

        Label status = new Label();
        status.setId("plan-mode-link-status");
        status.setWrapText(true);
        status.managedProperty().bind(status.textProperty().isNotEmpty());
        add.setOnAction(event -> {
            try {
                String text = link.getText().strip();
                URI url = new URI(text);
                if (url.getHost() == null || url.getUserInfo() != null
                        || !("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))) {
                    throw new URISyntaxException(text, "Expected an HTTP or HTTPS address");
                }
                addReference(text);
                status.setText("");
                link.clear();
            } catch (URISyntaxException invalid) {
                status.setText("Enter a complete HTTP or HTTPS URL.");
            }
        });

        Button remove = new Button("Remove selected source");
        remove.setId("plan-mode-remove-source");
        remove.disableProperty().bind(chosen.getSelectionModel().selectedItemProperty().isNull());
        remove.setOnAction(event -> chosen.getItems().remove(chosen.getSelectionModel().getSelectedIndex()));
        return new VBox(8, new Label("Sources for the next draft"), new HBox(8, link, add), chosen, remove, status);
    }

    private void addReference(String reference) {
        if (!chosen.getItems().contains(reference)) {
            chosen.getItems().add(reference);
        }
    }

    private void findPaths(Path workspace, String query, ListView<String> matches, Label status) {
        cancelWorkspaceSearch();
        matches.getItems().clear();
        status.setText("Searching workspace paths…");
        Task<PaletteFileSearch.Result> task = new Task<>() {
            @Override
            protected PaletteFileSearch.Result call() throws IOException {
                return PaletteFileSearch.search(workspace, query);
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            pending = null;
            var result = task.getValue();
            matches.getItems().setAll(result.files().stream().limit(SOURCE_LIMIT)
                    .map(workspace::relativize).map(Path::toString).toList());
            String message = result.files().isEmpty() ? "No matching paths found." : "";
            if (result.limited() || result.files().size() > SOURCE_LIMIT) {
                message = "Showing eight matches. Narrow the search to see other paths.";
            }
            if (result.unreadable() > 0) {
                message = (message + " Some paths could not be read.").strip();
            }
            status.setText(message);
        });
        task.setOnFailed(event -> {
            pending = null;
            status.setText("Could not search the workspace.");
        });
        Thread.ofVirtual().name("sylph-plan-sources").start(task);
    }

    BooleanBinding hasReferences() {
        return Bindings.isNotEmpty(chosen.getItems());
    }

    String draftSection() {
        return chosen.getItems().isEmpty() ? "" : chosen.getItems().stream()
                .map(source -> "- " + source.replace("\n", "\\n").replace("\r", "\\r"))
                .collect(Collectors.joining("\n", "\n## Sources\n", "\n"));
    }

    void cancelSearch() {
        cancelWorkspaceSearch();
        web.cancelSearch();
    }

    private void cancelWorkspaceSearch() {
        if (pending != null) {
            pending.setOnSucceeded(null);
            pending.setOnFailed(null);
            pending.cancel();
            pending = null;
        }
    }
}
