package dev.somgester.sylph;

import java.io.IOException;
import java.nio.file.Path;
import java.util.stream.Collectors;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

final class PlanModePage extends BorderPane implements AutoCloseable {

    private static final int SOURCE_LIMIT = 8;

    private Task<PaletteFileSearch.Result> sourceSearch;

    PlanModePage(Runnable onBack, Path workspace) {
        setId("plan-mode-page");
        setPadding(new Insets(16));
        Label title = new Label("Plan Mode Preview");
        title.getStyleClass().add("work-mode-title");
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);
        Button back = new Button("Back to editor");
        back.setOnAction(event -> onBack.run());
        HBox header = new HBox(12, title, back);
        header.setAlignment(Pos.CENTER_LEFT);

        Label hint = new Label("Build a local planning template from your goal and success criteria.");
        hint.getStyleClass().add("work-mode-hint");
        hint.setWrapText(true);

        TextField goal = new TextField();
        goal.setId("plan-mode-goal");
        goal.setPromptText("Add keyboard shortcuts to the settings page");
        Label goalLabel = fieldLabel("Feature goal", goal);
        TextField done = new TextField();
        done.setId("plan-mode-done");
        done.setPromptText("A user can find and use each shortcut");
        Label doneLabel = fieldLabel("Success criteria (optional)", done);
        TextField sourceQuery = new TextField();
        sourceQuery.setId("plan-mode-source-query");
        sourceQuery.setPromptText("settings shortcuts");
        Button draft = new Button("Draft plan");
        draft.setId("plan-mode-draft");
        draft.getStyleClass().add("work-mode-play");
        goal.setOnAction(event -> draft.fire());
        done.setOnAction(event -> draft.fire());
        sourceQuery.setOnAction(event -> draft.fire());
        VBox fields = new VBox(8, header, hint, goalLabel, goal, doneLabel, done);
        if (workspace != null) {
            fields.getChildren().addAll(fieldLabel("Workspace file search (optional)", sourceQuery), sourceQuery);
        }
        fields.getChildren().add(draft);
        setTop(fields);

        TextArea plan = new TextArea();
        plan.setId("plan-mode-output");
        plan.setAccessibleText("Editable plan");
        plan.setPromptText("Your draft plan will appear here.");
        plan.setWrapText(true);
        BorderPane.setMargin(plan, new Insets(12, 0, 12, 0));
        setCenter(plan);

        var searching = new SimpleBooleanProperty();
        draft.disableProperty().bind(Bindings.createBooleanBinding(
                () -> searching.get() || goal.getText().isBlank(), searching, goal.textProperty()));
        plan.editableProperty().bind(searching.not());
        draft.setOnAction(event -> {
            String content = draft(workspace, goal.getText().strip(), done.getText().strip());
            String query = sourceQuery.getText().strip();
            if (workspace != null && !query.isEmpty()) {
                Task<PaletteFileSearch.Result> task = new Task<>() {
                    @Override
                    protected PaletteFileSearch.Result call() throws IOException {
                        return PaletteFileSearch.search(workspace, query);
                    }
                };
                sourceSearch = task;
                searching.set(true);
                hint.setText("Searching workspace paths…");
                task.setOnSucceeded(doneSearching -> {
                    sourceSearch = null;
                    plan.setText(content + workspaceSources(workspace, task.getValue()));
                    plan.positionCaret(0);
                    searching.set(false);
                    hint.setText("Draft ready. Review the file paths for relevance.");
                });
                task.setOnFailed(failure -> {
                    sourceSearch = null;
                    plan.setText(content);
                    plan.positionCaret(0);
                    searching.set(false);
                    hint.setText("Draft ready. Could not search the workspace.");
                });
                Thread.ofVirtual().name("sylph-plan-sources").start(task);
                return;
            }
            plan.setText(content);
            plan.positionCaret(0);
            hint.setText("Draft ready to edit.");
        });
        Button copy = new Button("Copy plan");
        copy.disableProperty().bind(plan.textProperty().map(String::isBlank));
        copy.setOnAction(event -> {
            var content = new ClipboardContent();
            content.putString(plan.getText());
            boolean copied = Clipboard.getSystemClipboard().setContent(content);
            hint.setText(copied ? "Plan copied." : "Could not copy the plan.");
        });
        setBottom(copy);
    }

    private static String workspaceSources(Path workspace, PaletteFileSearch.Result result) {
        String paths = result.files().stream().limit(SOURCE_LIMIT)
                .map(workspace::relativize)
                .map(path -> "- " + path.toString().replace("\n", "\\n").replace("\r", "\\r"))
                .collect(Collectors.joining("\n", "", "\n"));
        String summary = result.files().isEmpty() ? "No matching paths found.\n" : paths;
        if (result.limited() || result.files().size() > SOURCE_LIMIT) {
            summary += "\nMore paths match. Narrow the search to find specific files.\n";
        }
        if (result.unreadable() > 0) {
            summary += "\nSome paths could not be read.\n";
        }
        return "\n## Workspace paths to review\n" + summary;
    }

    @Override
    public void close() {
        if (sourceSearch != null) {
            sourceSearch.setOnSucceeded(null);
            sourceSearch.setOnFailed(null);
            sourceSearch.cancel();
            sourceSearch = null;
        }
    }

    private static Label fieldLabel(String text, TextField field) {
        Label label = new Label(text);
        label.setLabelFor(field);
        return label;
    }

    private static String draft(Path workspace, String goal, String done) {
        Path name = workspace == null ? null : workspace.getFileName();
        String scope = workspace == null ? "" : "Workspace: " + (name == null ? workspace : name) + "\n\n";
        String acceptance = done.isEmpty() ? "Describe what the user should be able to do." : done;
        return """
                # %s

                %s## Success criteria
                %s

                ## Feasibility
                - Find the existing code and tests related to this goal.
                - List any dependencies or open questions before changing code.

                ## Implementation
                - Choose the smallest change that meets the success criteria.
                - Build and review that change before expanding scope.

                ## Verification
                - Test the success criteria through the normal user workflow.
                - Check one failure or edge case and note the result.
                """.formatted(goal, scope, acceptance);
    }
}
