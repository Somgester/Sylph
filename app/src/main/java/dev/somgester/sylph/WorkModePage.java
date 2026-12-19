package dev.somgester.sylph;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

final class WorkModePage extends BorderPane implements AutoCloseable {

    private enum Effort {
        LOW("Low", "Keep the solution and explanations brief."),
        MEDIUM("Medium", ""),
        HIGH("High", "Explain key decisions and important edge cases."),
        MAX("Max", "Consider alternatives and explain trade-offs and verification."),
        SOMGESTER("Somgester",
                "Evaluate alternatives, compatibility, failure cases, and verification before choosing an approach.");

        private final String label;

        private final String guidance;

        Effort(String label, String guidance) {
            this.label = label;
            this.guidance = guidance;
        }
    }

    private static final PseudoClass EXPLAINING = PseudoClass.getPseudoClass("explaining");

    private final VBox lines = new VBox(4);

    private static final String PROMPT_HINT = "Offline preview. Try “Add 12 and 3”, then select a line to explain it.";

    private static final String LOCAL_ACCESS_HINT =
            "Set the same SYLPH_WORK_MODE_ACCESS_TOKEN for Sylph and the local server.";

    private final boolean endpointRequested;

    private final String endpointError;

    private final WorkModeStream configuredStream;

    private final WorkModeCredentials credentials;

    private final WorkModeVoiceInput voice;

    private final WorkModeSpeechPlayback.Voice localSpeaker;

    private final WorkModeNarration narration;

    private WorkModeSpeechPlayback playback;

    private final Label hint = new Label(PROMPT_HINT);

    private VBox openLine;

    private String latestExplanation = "";

    private String openExplanation;

    private final ToggleButton pause = new ToggleButton("Pause");

    private final Timeline timer = new Timeline(new KeyFrame(Duration.millis(350), event -> revealNext()));

    private WorkModeReveal reveal;

    private Iterator<WorkModeExamples.Step> incoming;

    private Thread request;

    private WorkModeStream followUpStream;

    private Task<String> followUp;

    private boolean receiving;

    private Effort effort = Effort.MEDIUM;

    WorkModePage(Runnable onBack, String endpoint) {
        this(onBack, endpoint, new WorkModeCredentials());
    }

    WorkModePage(Runnable onBack, String endpoint, WorkModeCredentials credentials) {
        this(onBack, endpoint, credentials, LocalSpeechToText.configured());
    }

    WorkModePage(Runnable onBack, String endpoint, WorkModeCredentials credentials, WorkModeVoiceInput.Speech speech) {
        this(onBack, endpoint, credentials, speech, LocalTextToSpeech.configured());
    }

    WorkModePage(Runnable onBack, String endpoint, WorkModeCredentials credentials,
            WorkModeVoiceInput.Speech speech, WorkModeSpeechPlayback.Voice speaker) {
        this(onBack, WorkModeStream.configured(endpoint), endpoint != null && !endpoint.isBlank(),
                "Set SYLPH_WORK_MODE_URL to an HTTPS or loopback HTTP endpoint.", credentials, speech, speaker);
    }

    static WorkModePage forInstalledServer(Runnable onBack, WorkModeStream stream, WorkModeCredentials credentials) {
        return new WorkModePage(onBack, stream, credentials.activeProvider() != null,
                "The local Work Mode server is unavailable. Reopen Sylph to retry.", credentials,
                LocalSpeechToText.configured(), LocalTextToSpeech.configured());
    }

    private WorkModePage(Runnable onBack, WorkModeStream stream, boolean endpointRequested, String endpointError,
            WorkModeCredentials credentials, WorkModeVoiceInput.Speech speech, WorkModeSpeechPlayback.Voice speaker) {
        this.endpointRequested = endpointRequested;
        this.endpointError = endpointError;
        this.configuredStream = stream;
        this.credentials = credentials;
        localSpeaker = speaker;
        setId("work-mode-page");
        setPadding(new Insets(16));
        Label title = new Label("Work Mode Preview");
        title.getStyleClass().add("work-mode-title");
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);
        Button back = new Button("Back to editor");
        back.setId("work-mode-back");
        back.setOnAction(event -> onBack.run());
        HBox heading = new HBox(12, title, back);
        narration = speaker == null ? null : new WorkModeNarration(speaker, hint::setText);
        if (narration != null) {
            narration.setOnAction(event -> {
                if (narration.isSelected()) {
                    startNarration();
                }
            });
            heading.getChildren().add(1, narration);
        }
        heading.setAlignment(Pos.CENTER_LEFT);
        hint.getStyleClass().add("work-mode-hint");
        hint.setText(promptHint());
        hint.setWrapText(true);
        setTop(new VBox(5, heading, hint));
        lines.setId("work-mode-code");
        ScrollPane code = new ScrollPane(lines);
        code.getStyleClass().add("work-mode-surface");
        code.setFitToWidth(true);
        BorderPane.setMargin(code, new Insets(16, 0, 12, 0));
        setCenter(code);

        Button play = new Button("Play example");
        play.setId("work-mode-play");
        play.getStyleClass().add("work-mode-play");
        play.setOnAction(event -> startResponse(WorkModeExamples.MULTIPLICATION));
        pause.setId("work-mode-pause");
        pause.setDisable(true);
        pause.setOnAction(event -> setPaused(pause.isSelected()));
        TextField prompt = new TextField();
        prompt.setId("work-mode-prompt");
        prompt.setAccessibleText("Work Mode prompt");
        prompt.setPromptText(hasEndpoint() ? "Describe the code you want" : "Add 12 and 3");
        voice = speech == null ? null : new WorkModeVoiceInput(prompt, hint::setText, speech);
        if (voice != null) {
            heading.getChildren().add(1, voice);
        }
        Button submit = new Button("Run prompt");
        submit.setId("work-mode-submit");
        submit.getStyleClass().add("work-mode-play");
        submit.setOnAction(event -> submitPrompt(prompt.getText()));
        prompt.setOnAction(event -> submit.fire());
        HBox.setHgrow(prompt, Priority.ALWAYS);
        HBox controls = new HBox(8, prompt, submit, play, pause);
        if (configuredStream != null && !configuredStream.isLocalDemo()) {
            controls.getChildren().add(1, effortMenu());
        }
        controls.setAlignment(Pos.CENTER_LEFT);
        setBottom(controls);
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    private MenuButton effortMenu() {
        var menu = new MenuButton("Effort · Medium");
        menu.setId("work-mode-effort");
        var group = new ToggleGroup();
        for (Effort option : Effort.values()) {
            var item = new RadioMenuItem(option.label);
            item.setToggleGroup(group);
            item.setSelected(option == effort);
            item.setOnAction(event -> {
                item.setSelected(true);
                effort = option;
                menu.setText("Effort · " + option.label);
            });
            menu.getItems().add(item);
        }
        return menu;
    }

    private void submitPrompt(String prompt) {
        if (prompt.isBlank() || prompt.length() > 4000) {
            hint.setText("Enter a prompt of 1 to 4,000 characters.");
            return;
        }
        if (hasEndpoint()) {
            startStream(prompt.strip());
            return;
        }
        var steps = WorkModeExamples.respond(prompt);
        if (steps.isEmpty()) {
            hint.setText("Try “Add 12 and 3”. This offline preview accepts two whole numbers of up to nine digits.");
        } else {
            startResponse(steps);
        }
    }

    private void startResponse(List<WorkModeExamples.Step> steps) {
        resetResponse();
        hint.setText(promptHint());
        incoming = steps.iterator();
        timer.playFromStart();
    }

    private void startStream(String prompt) {
        WorkModeStream stream = configuredStream;
        if (stream == null) {
            hint.setText(endpointError);
            return;
        }
        var provider = stream.localProvider();
        String backendEffort = provider == null ? null : effort.name().toLowerCase(Locale.ROOT);
        String requestPrompt = provider != null || effort.guidance.isEmpty()
                ? prompt : effort.guidance + "\n\n" + prompt;
        if (requestPrompt.length() > 4000) {
            hint.setText("Shorten the prompt or choose Medium effort to fit the 4,000 character limit.");
            return;
        }
        var key = provider == null ? null : credentials.current(provider);
        resetResponse();
        followUpStream = stream.isLocalDemo() ? null : stream;
        WorkModeReveal response = reveal;
        receiving = true;
        hint.setText("Waiting for the Work Mode server…");
        request = Thread.startVirtualThread(() -> {
            try {
                stream.read(requestPrompt, key, backendEffort, line -> Platform.runLater(() -> {
                    if (reveal == response) {
                        hint.setText("Receiving code. Select a revealed line to explain it.");
                        response.receive(line.code(), line.explanation());
                    }
                }));
                Platform.runLater(() -> finishStream(response, "Response received."));
            } catch (IOException failure) {
                String message = streamFailure(failure, provider, "Could not complete the Work Mode response.");
                Platform.runLater(() -> finishStream(response, message));
            }
        });
        timer.playFromStart();
    }

    private void finishStream(WorkModeReveal response, String message) {
        if (reveal == response) {
            receiving = false;
            request = null;
            hint.setText(message);
        }
    }

    private boolean hasEndpoint() {
        return endpointRequested;
    }

    private String promptHint() {
        return hasEndpoint() ? "Run a prompt with your configured Work Mode server." : PROMPT_HINT;
    }

    private void resetResponse() {
        timer.stop();
        stopNarration();
        cancelStream();
        dismissExplanation();
        followUpStream = null;
        latestExplanation = "";
        lines.getChildren().clear();
        reveal = new WorkModeReveal();
        incoming = List.<WorkModeExamples.Step>of().iterator();
        pause.setDisable(false);
        setPaused(false);
    }

    private void cancelStream() {
        receiving = false;
        if (request != null) {
            request.interrupt();
            request = null;
        }
    }

    private void setPaused(boolean paused) {
        pause.setSelected(paused);
        pause.setText(paused ? "Resume" : "Pause");
        if (paused) {
            stopNarration();
            reveal.pause();
        } else {
            dismissExplanation();
            reveal.resume();
        }
    }

    private void revealNext() {
        if (incoming.hasNext()) {
            var step = incoming.next();
            reveal.receive(step.code(), Optional.of(step.explanation()));
        }
        if (pause.isSelected() || (narration != null && narration.isSpeaking())) {
            return;
        }
        var next = reveal.revealNext();
        if (next.isEmpty() && !receiving) {
            timer.stop();
            pause.setDisable(true);
        }
        next.ifPresent(line -> {
            appendLine(line);
            line.explanation().filter(text -> !text.isBlank()).ifPresent(text -> {
                latestExplanation = text;
                if (narration != null) {
                    narration.speak(text);
                }
            });
        });
    }

    private void startNarration() {
        String explanation = openExplanation == null ? latestExplanation : openExplanation;
        if (explanation.isBlank()) {
            hint.setText("Play an example or run a prompt to hear explanations.");
            return;
        }
        if (playback != null) {
            playback.close();
        }
        narration.speak(explanation);
    }

    private void stopNarration() {
        if (narration != null) {
            narration.stop();
        }
    }

    private void appendLine(WorkModeReveal.Line line) {
        Label number = new Label(Integer.toString(line.number()));
        number.getStyleClass().add("work-mode-line-number");
        Label code = new Label(line.code());
        code.getStyleClass().add("work-mode-line-code");
        HBox content = new HBox(12, number, code);
        content.setAlignment(Pos.CENTER_LEFT);
        if (line.explanation().isEmpty()) {
            content.getStyleClass().add("work-mode-line");
            lines.getChildren().add(content);
            return;
        }
        Label thought = new Label("•••");
        thought.getStyleClass().add("work-mode-thought");
        content.getChildren().add(thought);

        Button row = new Button();
        row.setId("work-mode-line-" + line.number());
        row.getStyleClass().add("work-mode-line");
        row.setMaxWidth(Double.MAX_VALUE);
        row.setGraphic(content);
        row.setAccessibleText("Explain line " + line.number() + ", " + line.code());
        row.setOnAction(event -> toggleExplanation((VBox) row.getParent(), line));
        lines.getChildren().add(new VBox(row));
    }

    private void toggleExplanation(VBox lineRow, WorkModeReveal.Line line) {
        boolean alreadyOpen = openLine == lineRow;
        dismissExplanation();
        if (alreadyOpen) {
            return;
        }
        if (!pause.isDisabled()) {
            setPaused(true);
        }
        openLine = lineRow;
        openLine.getChildren().getFirst().pseudoClassStateChanged(EXPLAINING, true);
        Label caption = new Label("Why this line?");
        caption.getStyleClass().add("work-mode-bubble-heading");
        openExplanation = line.explanation().orElseThrow();
        Label explanation = new Label(openExplanation);
        explanation.setId("work-mode-explanation");
        explanation.setWrapText(true);
        Region cloud = new Region();
        cloud.getStyleClass().add("work-mode-cloud");
        cloud.setMouseTransparent(true);
        VBox message = new VBox(4, caption, explanation);
        message.getStyleClass().add("work-mode-bubble-message");
        StackPane bubble = new StackPane(cloud, message);
        bubble.getStyleClass().add("work-mode-bubble");
        Region smallDot = new Region();
        smallDot.getStyleClass().add("work-mode-bubble-dot-small");
        Region dot = new Region();
        dot.getStyleClass().add("work-mode-bubble-dot");
        VBox annotation = new VBox(3, smallDot, dot, bubble);
        annotation.setId("work-mode-annotation");
        if (localSpeaker != null && !explanation.getText().isBlank()) {
            playback = new WorkModeSpeechPlayback(explanation.getText(), localSpeaker, this::stopNarration);
            annotation.getChildren().add(playback);
        }
        annotation.getChildren().add(questionForm(line));
        openLine.getChildren().add(annotation);
    }

    private VBox questionForm(WorkModeReveal.Line line) {
        TextField question = new TextField();
        question.setId("work-mode-question");
        question.setAccessibleText("Question about line " + line.number());
        question.setPromptText("What does this line do?");
        Button ask = new Button("Ask");
        ask.setId("work-mode-ask");
        ask.disableProperty().bind(question.textProperty().map(String::isBlank));
        Label answer = new Label();
        answer.setId("work-mode-answer");
        answer.getStyleClass().add("work-mode-hint");
        answer.setWrapText(true);
        answer.visibleProperty().bind(answer.textProperty().isNotEmpty());
        answer.managedProperty().bind(answer.visibleProperty());
        ask.setOnAction(event -> askAbout(line, question.getText().strip(), answer));
        question.setOnAction(event -> ask.fire());
        HBox.setHgrow(question, Priority.ALWAYS);
        VBox form = new VBox(6, new HBox(8, question, ask), answer);
        form.setMaxWidth(380);
        return form;
    }

    private void askAbout(WorkModeReveal.Line line, String question, Label answer) {
        cancelFollowUp();
        WorkModeStream stream = followUpStream;
        if (stream == null) {
            answer.setText(WorkModeExamples.answer(line, question));
            return;
        }
        String prompt = """
                Answer this follow-up about one code line in plain language, with a small example if useful.
                Put your answer in the explanation field. Use an empty code field. Do not continue generating code.

                """ + new Gson().toJson(Map.of("code", line.code(), "question", question));
        if (prompt.length() > 4000) {
            answer.setText("This line and question exceed the server limit. Try a shorter question.");
            return;
        }
        var provider = stream.localProvider();
        var key = provider == null ? null : credentials.current(provider);
        answer.setText("Waiting for an answer…");
        Task<String> task = new Task<>() {
            @Override
            protected String call() throws IOException {
                return stream.answer(prompt, key);
            }
        };
        followUp = task;
        task.setOnSucceeded(event -> {
            followUp = null;
            answer.setText(task.getValue());
        });
        task.setOnFailed(event -> {
            followUp = null;
            answer.setText(streamFailure(task.getException(), provider, "Could not get an answer. Try asking again."));
        });
        Thread.ofVirtual().name("sylph-work-follow-up").start(task);
    }

    private static String streamFailure(Throwable failure, WorkModeCredentials.Provider provider, String fallback) {
        return switch (failure) {
            case WorkModeStream.CredentialsRequired missing ->
                    "Set your " + provider + " key and model in Account settings.";
            case WorkModeStream.LocalAccessDenied denied -> LOCAL_ACCESS_HINT;
            case WorkModeStream.Busy busy -> "Work Mode is busy. Try again shortly.";
            case WorkModeStream.BifrostRejected rejected -> rejected.getMessage();
            case null, default -> fallback;
        };
    }

    private void cancelFollowUp() {
        if (followUp != null) {
            followUp.setOnSucceeded(null);
            followUp.setOnFailed(null);
            followUp.cancel();
            followUp = null;
        }
    }

    boolean dismissExplanation() {
        cancelFollowUp();
        if (playback != null) {
            playback.close();
            playback = null;
        }
        if (openLine == null) {
            return false;
        }
        stopNarration();
        openLine.getChildren().getFirst().pseudoClassStateChanged(EXPLAINING, false);
        openLine.getChildren().removeLast();
        openLine = null;
        openExplanation = null;
        return true;
    }

    @Override
    public void close() {
        timer.stop();
        stopNarration();
        if (voice != null) {
            voice.close();
        }
        cancelStream();
        dismissExplanation();
        reveal = null;
    }
}
