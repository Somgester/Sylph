package dev.somgester.sylph;

import java.net.URI;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

final class PlanModePage extends BorderPane implements AutoCloseable {

    private final PlanModeSources sources;

    private final WorkModeVoiceInput voice;

    private final WorkModeSpeechPlayback playback;

    private final PlanModeReview review;

    PlanModePage(Runnable onBack, Path workspace, PlanModeWebSearch webSearch, Consumer<URI> browse) {
        this(onBack, workspace, webSearch, browse, LocalSpeechToText.configured());
    }

    PlanModePage(Runnable onBack, Path workspace, PlanModeWebSearch webSearch, Consumer<URI> browse,
            WorkModeVoiceInput.Speech speech) {
        this(onBack, workspace, webSearch, browse, speech, LocalTextToSpeech.configured());
    }

    PlanModePage(Runnable onBack, Path workspace, PlanModeWebSearch webSearch, Consumer<URI> browse,
            WorkModeVoiceInput.Speech speech, WorkModeSpeechPlayback.Voice speaker) {
        this(onBack, workspace, webSearch, browse, speech, speaker, null, null, null);
    }

    PlanModePage(Runnable onBack, Path workspace, PlanModeWebSearch webSearch, Consumer<URI> browse,
            WorkModeVoiceInput.Speech speech, WorkModeSpeechPlayback.Voice speaker,
            WorkModeStream stream, WorkModeCredentials.Entry key, Consumer<String> openInEditor) {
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
        voice = speech == null ? null : new WorkModeVoiceInput(goal, hint::setText, speech,
                "Transcript added. Review your feature goal, then draft the plan.");
        HBox goalRow = new HBox(8, goal);
        goalRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(goal, Priority.ALWAYS);
        if (voice != null) {
            voice.setId("plan-mode-voice");
            goalRow.getChildren().add(voice);
        }
        TextField done = new TextField();
        done.setId("plan-mode-done");
        done.setPromptText("A user can find and use each shortcut");
        Label doneLabel = fieldLabel("Success criteria (optional)", done);
        Button draft = new Button("Draft plan");
        draft.setId("plan-mode-draft");
        draft.getStyleClass().add("work-mode-play");
        draft.disableProperty().bind(goal.textProperty().map(String::isBlank));
        goal.setOnAction(event -> draft.fire());
        done.setOnAction(event -> draft.fire());

        ToggleButton showSources = new ToggleButton("Sources");
        showSources.setId("plan-mode-show-sources");
        ToggleButton showFeasibility = new ToggleButton("Feasibility");
        showFeasibility.setId("plan-mode-show-feasibility");
        ToggleGroup panels = new ToggleGroup();
        showSources.setToggleGroup(panels);
        showFeasibility.setToggleGroup(panels);
        HBox actions = new HBox(8, draft, showSources, showFeasibility);
        setTop(new VBox(8, header, hint, goalLabel, goalRow, doneLabel, done, actions));

        TextArea plan = new TextArea();
        plan.setId("plan-mode-output");
        plan.setAccessibleText("Editable plan");
        plan.setPromptText("Your draft plan will appear here.");
        plan.setWrapText(true);

        sources = new PlanModeSources(workspace, webSearch, browse);
        sources.visibleProperty().bind(showSources.selectedProperty());
        sources.managedProperty().bind(sources.visibleProperty());
        review = stream == null || stream.isLocalDemo() || (stream.localProvider() != null && key == null)
                ? null : new PlanModeReview(goal.textProperty(), done.textProperty(), stream, key);
        var feasibility = new PlanModeFeasibility(done.textProperty(), sources.hasReferences(), review);
        feasibility.visibleProperty().bind(showFeasibility.selectedProperty());
        feasibility.managedProperty().bind(feasibility.visibleProperty());
        if (review != null) {
            feasibility.visibleProperty().addListener((observable, previous, visible) -> {
                if (!visible) {
                    review.close();
                }
            });
        }
        plan.visibleProperty().bind(panels.selectedToggleProperty().isNull());
        plan.managedProperty().bind(plan.visibleProperty());
        StackPane body = new StackPane(plan, sources, feasibility);
        BorderPane.setMargin(body, new Insets(12, 0, 12, 0));
        setCenter(body);

        Supplier<String> draftText = () -> draft(workspace, goal.getText().strip(), done.getText().strip(),
                feasibility.draftSection()) + sources.draftSection();
        draft.setOnAction(event -> {
            plan.setText(draftText.get());
            panels.selectToggle(null);
            plan.positionCaret(0);
            hint.setText("Draft ready to edit.");
        });
        if (review != null) {
            review.connectDraft(plan.textProperty(), section -> {
                if (plan.getText().isBlank()) {
                    plan.setText(draftText.get());
                }
                String text = plan.getText();
                String separator = text.endsWith("\n\n") ? "" : text.endsWith("\n") ? "\n" : "\n\n";
                plan.appendText(separator + section);
                panels.selectToggle(null);
                plan.positionCaret(text.length() + separator.length());
                hint.setText("Feasibility review added to the draft.");
            });
        }
        Button copy = new Button("Copy plan");
        copy.disableProperty().bind(plan.textProperty().map(String::isBlank));
        copy.setOnAction(event -> {
            var content = new ClipboardContent();
            content.putString(plan.getText());
            boolean copied = Clipboard.getSystemClipboard().setContent(content);
            hint.setText(copied ? "Plan copied." : "Could not copy the plan.");
        });
        HBox draftActions = new HBox(8, copy);
        if (openInEditor != null) {
            Button open = new Button("Open in editor");
            open.setId("plan-mode-open-editor");
            open.disableProperty().bind(plan.textProperty().map(String::isBlank));
            open.setOnAction(event -> openInEditor.accept(plan.getText()));
            draftActions.getChildren().add(open);
        }
        playback = speaker == null ? null : new WorkModeSpeechPlayback(plan.textProperty(), speaker);
        if (playback != null) {
            playback.visibleProperty().bind(plan.visibleProperty());
            playback.managedProperty().bind(playback.visibleProperty());
            plan.visibleProperty().addListener((observable, wasVisible, visible) -> {
                if (!visible) {
                    playback.close();
                }
            });
            draftActions.getChildren().add(playback);
        }
        setBottom(draftActions);
    }

    @Override
    public void close() {
        sources.cancelSearch();
        if (review != null) {
            review.close();
        }
        if (voice != null) {
            voice.close();
        }
        if (playback != null) {
            playback.close();
        }
    }

    private static Label fieldLabel(String text, TextField field) {
        Label label = new Label(text);
        label.setLabelFor(field);
        return label;
    }

    private static String draft(Path workspace, String goal, String done, String feasibility) {
        Path name = workspace == null ? null : workspace.getFileName();
        String scope = workspace == null ? "" : "Workspace: " + (name == null ? workspace : name) + "\n\n";
        String acceptance = done.isEmpty() ? "Describe what the user should be able to do." : done;
        return """
                # %s

                %s## Success criteria
                %s

                ## Feasibility
                %s

                ## Implementation
                - Choose the smallest change that meets the success criteria.
                - Build and review that change before expanding scope.

                ## Verification
                - Test the success criteria through the normal user workflow.
                - Check one failure or edge case and note the result.
                """.formatted(goal, scope, acceptance, feasibility);
    }
}
