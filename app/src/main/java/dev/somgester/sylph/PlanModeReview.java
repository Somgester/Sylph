package dev.somgester.sylph;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.beans.property.StringProperty;
import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

final class PlanModeReview extends VBox implements AutoCloseable {

    private static final String INSTRUCTIONS = """
            Review this proposed feature in plain language. Assess whether it is feasible, name its biggest risks,
            and suggest the smallest next step and one way to verify it. Clearly identify assumptions. You have
            only the supplied goal and success criteria. Do not claim to have read files or checked sources.
            Put your review in the explanation field with an empty code field. Do not generate code.

            """;

    private final Button request = new Button("Review with AI");

    private final Button add = new Button("Add review to draft");

    private final Label status = new Label();

    private final TextArea result = new TextArea();

    private Task<String> pending;

    PlanModeReview(StringProperty goal, StringProperty criteria, WorkModeStream stream,
            WorkModeCredentials.Entry key) {
        super(8);
        Label disclosure = new Label("Sends the feature goal and success criteria to your configured AI provider.");
        disclosure.setWrapText(true);
        request.setId("plan-mode-review");
        request.disableProperty().bind(goal.map(String::isBlank));
        status.setId("plan-mode-review-status");
        status.setWrapText(true);
        status.visibleProperty().bind(status.textProperty().isNotEmpty());
        status.managedProperty().bind(status.visibleProperty());
        result.setId("plan-mode-review-result");
        result.setAccessibleText("AI feasibility review");
        result.setEditable(false);
        result.setWrapText(true);
        result.setPrefRowCount(4);
        result.visibleProperty().bind(result.textProperty().isNotEmpty());
        result.managedProperty().bind(result.visibleProperty());
        add.setId("plan-mode-add-review");
        add.visibleProperty().bind(result.visibleProperty());
        add.managedProperty().bind(add.visibleProperty());
        getChildren().addAll(disclosure, new HBox(8, request, add), status, result);

        request.setOnAction(event -> {
            if (pending != null) {
                close();
            } else {
                String prompt = INSTRUCTIONS + new Gson().toJson(Map.of(
                        "goal", goal.get().strip(), "successCriteria", criteria.get().strip()));
                if (prompt.length() > 4000) {
                    status.setText("Shorten the feature goal or success criteria before requesting a review.");
                    return;
                }
                start(stream, key, prompt);
            }
        });
        goal.addListener((observable, previous, current) -> invalidateReview());
        criteria.addListener((observable, previous, current) -> invalidateReview());
    }

    void connectDraft(StringProperty draft, Consumer<String> addSection) {
        add.disableProperty().bind(Bindings.createBooleanBinding(
                () -> result.getText().isBlank() || draft.get().contains(reviewSection()),
                result.textProperty(), draft));
        add.setOnAction(event -> addSection.accept(reviewSection()));
    }

    private String reviewSection() {
        return "## AI feasibility review\n\n" + result.getText().strip() + "\n";
    }

    private void start(WorkModeStream stream, WorkModeCredentials.Entry key, String prompt) {
        result.clear();
        status.setText("Waiting for the feasibility review…");
        request.setText("Stop review");
        Task<String> task = new Task<>() {
            @Override
            protected String call() throws IOException {
                return stream.answer(prompt, key);
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            pending = null;
            request.setText("Review with AI");
            status.setText("");
            result.setText(task.getValue());
        });
        task.setOnFailed(event -> {
            pending = null;
            request.setText("Review with AI");
            status.setText(WorkModeStream.failureMessage(task.getException(), stream.localProvider(),
                    "Could not get a feasibility review. Try again."));
        });
        Thread.ofVirtual().name("sylph-plan-review").start(task);
    }

    private void invalidateReview() {
        close();
        status.setText("");
        result.clear();
    }

    @Override
    public void close() {
        if (pending != null) {
            pending.setOnSucceeded(null);
            pending.setOnFailed(null);
            pending.cancel();
            pending = null;
            request.setText("Review with AI");
            status.setText("");
        }
    }
}
