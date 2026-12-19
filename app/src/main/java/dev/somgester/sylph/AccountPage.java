package dev.somgester.sylph;

import java.io.IOException;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Control;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

final class AccountPage extends ScrollPane implements AutoCloseable {

    private final Label identity = label("", "account-name");

    private final Label detail = label("", "settings-description");

    private final Label avatar = label("", "account-avatar");

    private final Label status = label("", "settings-description");

    private final Button signIn = new Button("Continue in browser");

    private final Button signOut = new Button("Sign out");

    private final Button cancel = new Button("Cancel");

    private final Hyperlink openBrowser = new Hyperlink("Open browser again");

    private Task<String> gatewayLookup;

    AccountPage(AccountController controller, Runnable onBack, WorkModeCredentials credentials,
            WorkModeStream workMode) {
        this(controller, onBack, credentials, workMode, false);
    }

    AccountPage(AccountController controller, Runnable onBack, WorkModeCredentials credentials,
            WorkModeStream workMode, boolean managed) {
        setId("account-page");
        setFitToWidth(true);
        setFitToHeight(true);
        Label title = label("Account", "settings-title");
        Button back = new Button("← Back to editor");
        back.setId("account-back");
        back.setOnAction(event -> onBack.run());
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);
        HBox heading = new HBox(16, title, back);
        heading.setAlignment(Pos.CENTER_LEFT);
        var profile = controller.profileProperty();
        var guest = profile.isNull();
        var guestIcon = AppIcon.symbol(AppIcon.Symbol.ACCOUNT);
        avatar.textProperty().bind(Bindings.createStringBinding(
                () -> profile.get() == null ? "" : AccountMenu.initials(profile.get().name()), profile));
        avatar.graphicProperty().bind(Bindings.createObjectBinding(
                () -> profile.get() == null ? guestIcon : null, profile));
        identity.setId("account-identity");
        identity.textProperty().bind(Bindings.createStringBinding(
                () -> profile.get() == null ? "Guest" : profile.get().name(), profile));
        detail.textProperty().bind(Bindings.createStringBinding(() -> {
            var current = profile.get();
            return current == null ? "You can edit local files as a guest."
                    : current.email() == null || current.email().isBlank() ? "Signed in" : current.email();
        }, profile));
        HBox profileRow = new HBox(14, avatar, new VBox(3, identity, detail));
        profileRow.setAlignment(Pos.CENTER_LEFT);
        profileRow.getStyleClass().add("account-profile");
        status.setId("account-status");
        status.textProperty().bind(controller.statusProperty());
        signIn.setId("account-sign-in");
        signIn.disableProperty().bind(
                controller.busyProperty().or(guest.not()));
        if (!controller.configured()) {
            signIn.disableProperty().unbind();
            signIn.setDisable(true);
        }
        signIn.setOnAction(event -> controller.signIn());
        signIn.visibleProperty().bind(guest);
        signIn.managedProperty().bind(signIn.visibleProperty());
        signOut.setId("account-sign-out");
        signOut.disableProperty().bind(controller.busyProperty().or(guest));
        signOut.visibleProperty().bind(guest.not());
        signOut.managedProperty().bind(signOut.visibleProperty());
        signOut.setOnAction(event -> controller.signOut());
        cancel.setId("account-cancel");
        cancel.disableProperty().bind(controller.busyProperty().not());
        cancel.visibleProperty().bind(controller.busyProperty());
        cancel.managedProperty().bind(cancel.visibleProperty());
        cancel.setOnAction(event -> controller.cancel());
        openBrowser.setId("account-open-browser");
        openBrowser.visibleProperty().bind(controller.browserUriProperty().isNotNull());
        openBrowser.managedProperty().bind(openBrowser.visibleProperty());
        openBrowser.setOnAction(event -> controller.reopenBrowser());
        Label description = label("Sign in or create an account in your browser. Use your password, "
                + "Google, or GitHub when your server offers them.", "settings-description");
        if (controller.configured()) {
            description.visibleProperty().bind(guest);
        } else {
            description.setVisible(false);
        }
        description.managedProperty().bind(description.visibleProperty());
        FlowPane actions = new FlowPane(8, 8, signIn, signOut, cancel, openBrowser);
        actions.setAlignment(Pos.CENTER_LEFT);
        VBox card = new VBox(14, profileRow, description, actions, status);
        card.getStyleClass().add("account-card");
        Label privacy = label("Your sign-in session ends when you close Sylph. Your files stay on this device.",
                "settings-description");
        VBox content = new VBox(16, heading, card, privacy, providerSettings(credentials, workMode, managed));
        content.setMaxWidth(540);
        StackPane layout = new StackPane(content);
        layout.setAlignment(Pos.TOP_CENTER);
        layout.setPadding(new Insets(26, 24, 24, 24));
        setContent(layout);
    }

    private VBox providerSettings(WorkModeCredentials credentials, WorkModeStream workMode, boolean managed) {
        Label title = label("Work Mode API keys", "account-name");
        var provider = new ComboBox<WorkModeCredentials.Provider>();
        provider.setId("account-provider");
        provider.setAccessibleText("Work Mode provider");
        provider.setMaxWidth(Double.MAX_VALUE);
        provider.getItems().setAll(WorkModeCredentials.Provider.values());
        boolean usesBifrost = workMode != null && workMode.localProvider() == WorkModeCredentials.Provider.BIFROST;
        if (managed && credentials.activeProvider() != null) {
            provider.setValue(credentials.activeProvider());
        } else {
            provider.setValue(usesBifrost && !managed
                    ? WorkModeCredentials.Provider.BIFROST : WorkModeCredentials.Provider.OPENAI);
        }
        PasswordField key = new PasswordField();
        key.setId("account-provider-key");
        key.setPromptText("Paste your key");
        key.setAccessibleText("API key");
        TextField model = new TextField();
        model.setId("account-provider-model");
        model.setPromptText("Exact ID from your provider");
        model.setAccessibleText("Model ID");
        Label modelHelp = label("Use the exact ID from your provider’s model list.", "settings-description");
        TextField baseUrl = new TextField();
        baseUrl.setId("account-bifrost-base-url");
        baseUrl.setPromptText("https://gateway.example/openai/v1");
        VBox gatewayField = providerField("Gateway base URL", baseUrl);
        Label gatewayHelp = label("", "settings-description");
        gatewayHelp.setId("account-bifrost-host");
        gatewayHelp.visibleProperty().bind(provider.valueProperty().isEqualTo(WorkModeCredentials.Provider.BIFROST));
        gatewayHelp.managedProperty().bind(gatewayHelp.visibleProperty());
        gatewayField.visibleProperty().bind(gatewayHelp.visibleProperty());
        gatewayField.managedProperty().bind(gatewayField.visibleProperty());
        Runnable refreshGateway = () -> {
            cancelGatewayLookup();
            if (getScene() != null && provider.getValue() == WorkModeCredentials.Provider.BIFROST) {
                if (usesBifrost) {
                    loadGatewayHost(workMode, gatewayHelp);
                } else if (managed) {
                    gatewayHelp.setText("The local Work Mode server is unavailable.");
                } else {
                    gatewayHelp.setText("Point Work Mode at the local Bifrost route to check the gateway host.");
                }
            }
        };
        provider.valueProperty().addListener((observable, previous, selected) -> refreshGateway.run());
        sceneProperty().addListener((observable, previous, scene) -> refreshGateway.run());
        Label feedback = label("", "settings-description");
        Runnable refresh = () -> {
            var entry = credentials.current(provider.getValue());
            modelHelp.setText(provider.getValue() == WorkModeCredentials.Provider.BIFROST
                    ? "Use the gateway model ID or alias, such as fabric/coding-model."
                    : "Use the exact ID from your provider’s model list.");
            key.clear();
            model.setText(entry == null ? "" : entry.model());
            baseUrl.setText(entry == null || entry.baseUrl() == null ? "" : entry.baseUrl());
            feedback.setText(entry == null ? "" : "Key set for this session.");
        };
        provider.setOnAction(event -> refresh.run());
        refresh.run();
        Button save = new Button("Use for this session");
        save.setId("account-provider-save");
        save.setOnAction(event -> {
            try {
                var selected = provider.getValue();
                var saved = credentials.current(selected);
                String url = baseUrl.getText().strip();
                String sessionKey = key.getText();
                if (managed && saved != null && sessionKey.isEmpty()) {
                    if (selected == WorkModeCredentials.Provider.BIFROST
                            && !java.util.Objects.equals(saved.baseUrl(), url.isEmpty() ? null : url)) {
                        feedback.setText("Enter your Bifrost key again when changing the gateway URL.");
                        return;
                    }
                    sessionKey = saved.key();
                }
                credentials.set(selected, sessionKey, model.getText(), url);
                key.clear();
                feedback.setText(managed ? "Using " + selected + " for this session." : "Key set for this session.");
            } catch (IllegalArgumentException invalid) {
                feedback.setText(invalid.getMessage());
            }
        });
        Button clear = new Button("Clear key");
        clear.setId("account-provider-clear");
        clear.setOnAction(event -> {
            credentials.clear(provider.getValue());
            key.clear();
            baseUrl.clear();
            feedback.setText("Key cleared.");
        });
        Label note = label("Your keys are kept for this Sylph session.", "settings-description");
        VBox modelField = providerField("Model ID", model);
        modelField.getChildren().add(modelHelp);
        feedback.visibleProperty().bind(feedback.textProperty().isNotEmpty());
        feedback.managedProperty().bind(feedback.visibleProperty());
        VBox card = new VBox(12, new VBox(4, title, note), providerField("Provider", provider),
                gatewayField, gatewayHelp, providerField("API key", key), modelField,
                new FlowPane(8, 8, save, clear), feedback);
        card.getStyleClass().addAll("account-card", "account-provider-form");
        return card;
    }

    private void loadGatewayHost(WorkModeStream workMode, Label gatewayHelp) {
        gatewayHelp.setText("Checking the Bifrost gateway host…");
        Task<String> task = new Task<>() {
            @Override
            protected String call() throws IOException {
                return workMode.bifrostGatewayHost();
            }
        };
        gatewayLookup = task;
        task.setOnSucceeded(event -> {
            gatewayLookup = null;
            gatewayHelp.setText(task.getValue() == null ? "Enter your company’s Bifrost base URL."
                    : "Server gateway at " + task.getValue() + ". Leave the URL blank to use it.");
        });
        task.setOnFailed(event -> {
            gatewayLookup = null;
            gatewayHelp.setText("Could not check the Bifrost host. Check the local Work Mode server.");
        });
        Thread.ofVirtual().name("sylph-bifrost-host").start(task);
    }

    private void cancelGatewayLookup() {
        if (gatewayLookup != null) {
            gatewayLookup.setOnSucceeded(null);
            gatewayLookup.setOnFailed(null);
            gatewayLookup.cancel();
            gatewayLookup = null;
        }
    }

    private static VBox providerField(String name, Control input) {
        Label title = label(name, "account-provider-label");
        title.setLabelFor(input);
        return new VBox(5, title, input);
    }

    @Override
    public void close() {
        cancelGatewayLookup();
        identity.textProperty().unbind();
        detail.textProperty().unbind();
        avatar.textProperty().unbind();
        avatar.graphicProperty().unbind();
        status.textProperty().unbind();
        signIn.disableProperty().unbind();
        signOut.disableProperty().unbind();
        cancel.disableProperty().unbind();
        signIn.visibleProperty().unbind();
        signIn.managedProperty().unbind();
        signOut.visibleProperty().unbind();
        signOut.managedProperty().unbind();
        cancel.visibleProperty().unbind();
        cancel.managedProperty().unbind();
        openBrowser.visibleProperty().unbind();
        openBrowser.managedProperty().unbind();
    }

    private static Label label(String text, String style) {
        Label result = new Label(text);
        result.getStyleClass().add(style);
        result.setWrapText(true);
        return result;
    }
}
