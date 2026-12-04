package dev.somgester.sylph;

import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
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

    AccountPage(AccountController controller, Runnable onBack) {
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
        VBox content = new VBox(16, heading, card, privacy);
        content.setMaxWidth(540);
        StackPane layout = new StackPane(content);
        layout.setAlignment(Pos.TOP_CENTER);
        layout.setPadding(new Insets(26, 24, 24, 24));
        setContent(layout);
    }

    @Override
    public void close() {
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
