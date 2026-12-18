package dev.somgester.sylph;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

final class PlanModeWebSources extends VBox {

    private final TextField query = new TextField();

    private final ListView<PlanModeWebSearch.Result> matches = new ListView<>();

    private final Label status = new Label();

    private final PlanModeWebSearch lookup;

    private Task<List<PlanModeWebSearch.Result>> pending;

    PlanModeWebSources(PlanModeWebSearch lookup, Consumer<String> addReference, Consumer<URI> browse) {
        super(8);
        this.lookup = lookup;
        query.setId("plan-mode-web-query");
        query.setAccessibleText("Wikipedia search terms");
        query.setPromptText("Search Wikipedia");
        HBox.setHgrow(query, Priority.ALWAYS);
        Button search = new Button("Search");
        search.setId("plan-mode-web-search");
        search.disableProperty().bind(query.textProperty().map(String::isBlank));
        search.setOnAction(event -> search());
        query.setOnAction(event -> search.fire());

        matches.setId("plan-mode-web-matches");
        matches.setAccessibleText("Wikipedia results");
        matches.setPlaceholder(new Label("No results to show"));
        VBox.setVgrow(matches, Priority.ALWAYS);
        var selection = matches.getSelectionModel().selectedItemProperty();

        Button open = new Button("Open article");
        open.setId("plan-mode-open-article");
        open.disableProperty().bind(Bindings.isNull(selection));
        open.setOnAction(event -> browse.accept(selection.get().uri()));
        Button add = new Button("Add article");
        add.setId("plan-mode-add-article");
        add.disableProperty().bind(Bindings.isNull(selection));
        add.setOnAction(event -> addReference.accept(selection.get().uri().toString()));

        Label sharing = new Label("Search sends these terms to English Wikipedia.");
        sharing.setWrapText(true);
        status.setId("plan-mode-web-status");
        status.setWrapText(true);
        status.managedProperty().bind(status.textProperty().isNotEmpty());
        getChildren().addAll(new HBox(8, query, search), sharing, matches, new HBox(8, open, add), status);
    }

    private void search() {
        String terms = query.getText().strip();
        cancelSearch();
        matches.getItems().clear();
        if (terms.length() > 256) {
            status.setText("Use 256 characters or fewer.");
            return;
        }
        status.setText("Searching Wikipedia…");
        Task<List<PlanModeWebSearch.Result>> task = new Task<>() {
            @Override
            protected List<PlanModeWebSearch.Result> call() throws IOException {
                return lookup.search(terms);
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            pending = null;
            matches.getItems().setAll(task.getValue());
            status.setText(matches.getItems().isEmpty() ? "No matching articles found." : "");
        });
        task.setOnFailed(event -> {
            pending = null;
            status.setText("Wikipedia search failed. Try again.");
        });
        Thread.ofVirtual().name("sylph-plan-web").start(task);
    }

    void cancelSearch() {
        if (pending != null) {
            pending.setOnSucceeded(null);
            pending.setOnFailed(null);
            pending.cancel();
            pending = null;
        }
    }
}
