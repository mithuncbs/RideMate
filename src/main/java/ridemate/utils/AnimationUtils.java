package ridemate.utils;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.MouseEvent;
import javafx.util.Duration;

/** Small, reusable JavaFX animations used throughout RideMate. Durations are kept short on purpose. */
public final class AnimationUtils {

    private static final String BUTTON_KEY = "ridemate.button-animation";
    private static final String HOVER_KEY = "ridemate.hover-lift";

    private AnimationUtils() {
    }

    /** Subtle fade-and-rise entrance for a whole screen; also wires hover/press effects for its controls. */
    public static void playScreenEntrance(Node root) {
        if (root == null) {
            return;
        }
        slideUpAndFadeIn(root, 260, 10);
        installInteractions(root);
    }

    /** Wires button hover/press feedback and card hover lift for every node below {@code root}. */
    public static void installInteractions(Node root) {
        installButtonAnimations(root);
        installHoverLift(root);
    }

    public static void fadeIn(Node node) {
        fadeIn(node, 220);
    }

    public static void fadeIn(Node node, double millis) {
        if (node == null) {
            return;
        }
        node.setOpacity(0);
        FadeTransition fade = new FadeTransition(Duration.millis(millis), node);
        fade.setFromValue(0);
        fade.setToValue(1);
        fade.setInterpolator(Interpolator.EASE_OUT);
        fade.play();
    }

    public static void slideUpAndFadeIn(Node node, double millis, double distance) {
        if (node == null) {
            return;
        }
        node.setOpacity(0);
        node.setTranslateY(distance);

        FadeTransition fade = new FadeTransition(Duration.millis(millis), node);
        fade.setFromValue(0);
        fade.setToValue(1);

        TranslateTransition rise = new TranslateTransition(Duration.millis(millis), node);
        rise.setFromY(distance);
        rise.setToY(0);

        ParallelTransition both = new ParallelTransition(fade, rise);
        both.setInterpolator(Interpolator.EASE_OUT);
        both.play();
    }

    /** Hover growth + press feedback for buttons, without replacing their action. Safe to call repeatedly. */
    public static void installButtonAnimations(Node node) {
        if ((node instanceof Button || node instanceof ToggleButton)
                && !node.getProperties().containsKey(BUTTON_KEY)) {
            node.getProperties().put(BUTTON_KEY, Boolean.TRUE);
            final boolean[] hovering = {false};

            node.addEventHandler(MouseEvent.MOUSE_ENTERED, event -> {
                hovering[0] = true;
                if (!node.isDisabled()) {
                    scaleTo(node, 1.02, 120);
                }
            });
            node.addEventHandler(MouseEvent.MOUSE_EXITED, event -> {
                hovering[0] = false;
                scaleTo(node, 1, 120);
            });
            node.addEventHandler(MouseEvent.MOUSE_PRESSED, event -> {
                if (!node.isDisabled()) {
                    scaleTo(node, 0.97, 70);
                }
            });
            node.addEventHandler(MouseEvent.MOUSE_RELEASED, event ->
                    scaleTo(node, hovering[0] && !node.isDisabled() ? 1.02 : 1, 90));
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                installButtonAnimations(child);
            }
        }
    }

    /** Nodes with the style class "hover-lift" rise slightly under the mouse (the CSS adds the shadow). */
    public static void installHoverLift(Node node) {
        if (node.getStyleClass().contains("hover-lift") && !node.getProperties().containsKey(HOVER_KEY)) {
            node.getProperties().put(HOVER_KEY, Boolean.TRUE);
            node.addEventHandler(MouseEvent.MOUSE_ENTERED, event -> translateYTo(node, -2, 140));
            node.addEventHandler(MouseEvent.MOUSE_EXITED, event -> translateYTo(node, 0, 160));
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                installHoverLift(child);
            }
        }
    }

    private static void scaleTo(Node node, double scale, double millis) {
        ScaleTransition transition = new ScaleTransition(Duration.millis(millis), node);
        transition.setToX(scale);
        transition.setToY(scale);
        transition.setInterpolator(Interpolator.EASE_OUT);
        transition.play();
    }

    private static void translateYTo(Node node, double y, double millis) {
        TranslateTransition transition = new TranslateTransition(Duration.millis(millis), node);
        transition.setToY(y);
        transition.setInterpolator(Interpolator.EASE_OUT);
        transition.play();
    }
}
