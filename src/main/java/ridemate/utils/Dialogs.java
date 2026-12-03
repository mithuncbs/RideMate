package ridemate.utils;

import javafx.animation.FadeTransition;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.stage.Window;
import javafx.util.Duration;
import ridemate.App;

import java.util.Objects;

/** Styled dialogs that fade in. */
public final class Dialogs {

    private Dialogs() {
    }

    /** Applies the shared stylesheet, owner window and a short fade-in to any dialog. */
    public static void style(Dialog<?> dialog) {
        DialogPane pane = dialog.getDialogPane();
        pane.getStylesheets().add(Objects.requireNonNull(
                Dialogs.class.getResource("/ridemate/styles/theme.css")).toExternalForm());
        pane.getStyleClass().add("app-dialog");
        Window owner = App.getWindow();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setOnShowing(e -> pane.setOpacity(0));
        dialog.setOnShown(e -> {
            FadeTransition fade = new FadeTransition(Duration.millis(160), pane);
            fade.setFromValue(0);
            fade.setToValue(1);
            fade.play();
            AnimationUtils.installButtonAnimations(pane);
        });
    }

    /** Confirmation for destructive or irreversible actions. Returns true only if the user confirms. */
    public static boolean confirm(String title, String header, String content, String confirmText, boolean destructive) {
        ButtonType yes = new ButtonType(confirmText, ButtonBar.ButtonData.OK_DONE);
        ButtonType no = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.NONE, content, yes, no);
        alert.setTitle(title);
        alert.setHeaderText(header);
        style(alert);

        Node yesButton = alert.getDialogPane().lookupButton(yes);
        yesButton.getStyleClass().add(destructive ? "button-danger" : "button-primary");
        alert.getDialogPane().lookupButton(no).getStyleClass().add("button-ghost");
        return alert.showAndWait().filter(result -> result == yes).isPresent();
    }

    public static void info(String title, String header, String content) {
        show(Alert.AlertType.INFORMATION, title, header, content);
    }

    public static void error(String title, String header, String content) {
        show(Alert.AlertType.ERROR, title, header, content);
    }

    private static void show(Alert.AlertType type, String title, String header, String content) {
        Alert alert = new Alert(type, content, ButtonType.OK);
        alert.setTitle(title);
        alert.setHeaderText(header);
        style(alert);
        alert.getDialogPane().lookupButton(ButtonType.OK).getStyleClass().add("button-primary");
        alert.showAndWait();
    }
}
