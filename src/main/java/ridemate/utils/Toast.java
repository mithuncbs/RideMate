package ridemate.utils;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Non-blocking toast messages shown at the top of the window. */
public final class Toast {

    public enum Kind { SUCCESS, ERROR, INFO }

    private static final int MAX_VISIBLE = 3;
    private static VBox layer;

    private Toast() {
    }

    /** Called once by App with the overlay container that sits above every screen. */
    public static void install(VBox toastLayer) {
        layer = toastLayer;
    }

    /** Removes every visible toast (used when the signed-in user changes so messages never leak between sessions). */
    public static void clear() {
        if (layer != null) {
            layer.getChildren().clear();
        }
    }

    public static void success(String message) { show(message, Kind.SUCCESS); }
    public static void error(String message) { show(message, Kind.ERROR); }
    public static void info(String message) { show(message, Kind.INFO); }

    public static void show(String message, Kind kind) {
        if (message == null || message.isBlank()) {
            return;
        }
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> show(message, kind));
            return;
        }
        if (layer == null) {
            return;
        }

        String icon = switch (kind) {
            case SUCCESS -> "✓  ";
            case ERROR -> "!  ";
            case INFO -> "i  ";
        };
        Label toast = new Label(icon + message);
        toast.setWrapText(true);
        toast.setMaxWidth(460);
        toast.getStyleClass().addAll("toast", "toast-" + kind.name().toLowerCase());

        while (layer.getChildren().size() >= MAX_VISIBLE) {
            layer.getChildren().remove(0);
        }
        layer.getChildren().add(toast);

        toast.setOpacity(0);
        toast.setTranslateY(-14);
        FadeTransition in = new FadeTransition(Duration.millis(180), toast);
        in.setToValue(1);
        TranslateTransition slide = new TranslateTransition(Duration.millis(180), toast);
        slide.setToY(0);
        ParallelTransition appear = new ParallelTransition(in, slide);

        PauseTransition hold = new PauseTransition(Duration.seconds(kind == Kind.ERROR ? 4.5 : 3));
        FadeTransition out = new FadeTransition(Duration.millis(220), toast);
        out.setToValue(0);

        SequentialTransition life = new SequentialTransition(appear, hold, out);
        life.setOnFinished(e -> layer.getChildren().remove(toast));
        toast.setOnMouseClicked(e -> {
            life.stop();
            layer.getChildren().remove(toast);
        });
        life.play();
    }
}
