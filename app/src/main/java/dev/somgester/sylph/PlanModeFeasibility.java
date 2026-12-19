package dev.somgester.sylph;

import java.util.StringJoiner;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableStringValue;
import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

final class PlanModeFeasibility extends ScrollPane {

    private final TextArea evidence = notesField("plan-mode-evidence",
            "The settings page already lists commands and their shortcuts.");

    private final TextArea blockers = notesField("plan-mode-blockers",
            "Some shortcuts may conflict with keys reserved by the operating system.");

    private final TextArea questions = notesField("plan-mode-questions",
            "Should users be able to reset one shortcut or only all shortcuts?");

    PlanModeFeasibility(ObservableStringValue criteria, ObservableBooleanValue hasSources, PlanModeReview review) {
        setId("plan-mode-feasibility");
        setFitToWidth(true);
        Label guidance = new Label();
        guidance.setId("plan-mode-feasibility-guidance");
        guidance.setWrapText(true);
        guidance.textProperty().bind(Bindings.createStringBinding(() -> {
            if (!blockers.getText().isBlank()) {
                return "Work out how to clear the blockers before starting implementation.";
            }
            if (!questions.getText().isBlank()) {
                return "Answer the questions that could change the scope or approach.";
            }
            if (criteria.get().isBlank()) {
                return "Add success criteria so you can tell when the change works.";
            }
            return "Review the evidence and note what you still need to check.";
        }, blockers.textProperty(), questions.textProperty(), criteria));

        Label evidencePrompt = prompt("What already supports this goal?", evidence);
        evidencePrompt.textProperty().bind(Bindings.when(hasSources)
                .then("What did you learn from your chosen sources?")
                .otherwise("What already supports this goal?"));
        VBox fields = new VBox(8, guidance, evidencePrompt, evidence,
                prompt("What could block the work?", blockers), blockers,
                prompt("What still needs an answer?", questions), questions);
        if (review != null) {
            fields.getChildren().add(1, review);
        }
        fields.setPadding(new Insets(0, 8, 0, 0));
        setContent(fields);
    }

    private static TextArea notesField(String id, String example) {
        TextArea field = new TextArea();
        field.setId(id);
        field.setPromptText(example);
        field.setWrapText(true);
        field.setPrefRowCount(2);
        return field;
    }

    private static Label prompt(String text, TextArea field) {
        Label label = new Label(text);
        label.setLabelFor(field);
        return label;
    }

    String draftSection() {
        StringJoiner sections = new StringJoiner("\n\n").setEmptyValue("""
                - Find the existing code and tests related to this goal.
                - List any dependencies or open questions before changing code.""");
        addNotes(sections, "Evidence", evidence.getText());
        addNotes(sections, "Blockers", blockers.getText());
        addNotes(sections, "Open questions", questions.getText());
        return sections.toString();
    }

    private static void addNotes(StringJoiner sections, String title, String notes) {
        if (!notes.isBlank()) {
            sections.add("### " + title + "\n" + notes.strip());
        }
    }
}
