package ridemate.utils;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

/** Round initials avatar (no image storage exists, so initials are the profile picture). */
public final class Avatar {

    private static final String[] PALETTE = {
            "#2b7bc4", "#0f9d8a", "#7c5cc4", "#c4682b", "#c43b6b", "#4b8a2f", "#3a6ea5", "#a5603a"
    };

    private Avatar() {
    }

    public static StackPane create(String initials, String colorSeed, double size) {
        int index = Math.floorMod(colorSeed == null ? 0 : colorSeed.hashCode(), PALETTE.length);
        Circle circle = new Circle(size / 2, Color.web(PALETTE[index]));
        Label label = new Label(initials == null ? "?" : initials);
        label.getStyleClass().add("avatar-text");
        label.setStyle("-fx-font-size: " + Math.round(size * 0.38) + "px;");
        StackPane pane = new StackPane(circle, label);
        pane.setAlignment(Pos.CENTER);
        pane.setMinSize(size, size);
        pane.setPrefSize(size, size);
        pane.setMaxSize(size, size);
        return pane;
    }
}
