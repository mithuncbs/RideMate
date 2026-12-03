package ridemate.utils;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import ridemate.services.RatingService;

import java.util.Optional;

/** Dialog for rating a driver after a completed ride: 1–5 stars and an optional review. */
public final class RatingDialog {

    public record Result(int stars, String review) {
    }

    private static final String[] WORDS = {"Tap a star to rate", "Poor", "Fair", "Good", "Very good", "Excellent"};

    private RatingDialog() {
    }

    public static Optional<Result> show(String driverName, String routeText) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Rate your driver");
        dialog.setHeaderText("How was your ride with " + driverName + "?");
        Dialogs.style(dialog);

        ButtonType submit = new ButtonType("Submit rating", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(submit, new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE));
        Node submitButton = dialog.getDialogPane().lookupButton(submit);
        submitButton.getStyleClass().add("button-primary");
        submitButton.setDisable(true);

        final int[] selected = {0};
        Button[] stars = new Button[5];
        Label word = new Label(WORDS[0]);
        word.getStyleClass().add("muted-text");

        HBox starRow = new HBox(2);
        starRow.setAlignment(Pos.CENTER);
        for (int i = 0; i < 5; i++) {
            final int value = i + 1;
            Button star = new Button("★");
            star.getStyleClass().add("star-button");
            star.setFocusTraversable(false);
            star.setOnMouseEntered(e -> paint(stars, value, word));
            star.setOnMouseExited(e -> paint(stars, selected[0], word));
            star.setOnAction(e -> {
                selected[0] = value;
                paint(stars, value, word);
                submitButton.setDisable(false);
            });
            stars[i] = star;
            starRow.getChildren().add(star);
        }

        Label route = new Label(routeText);
        route.getStyleClass().add("muted-text");

        TextArea review = new TextArea();
        review.setPromptText("Write a review (optional)");
        review.setWrapText(true);
        review.setPrefRowCount(4);
        Label counter = new Label("0 / " + RatingService.MAX_REVIEW_LENGTH);
        counter.getStyleClass().add("muted-text");
        review.textProperty().addListener((obs, oldValue, text) -> {
            if (text.length() > RatingService.MAX_REVIEW_LENGTH) {
                review.setText(oldValue);                 // hard limit, same as the service enforces
            } else {
                counter.setText(text.length() + " / " + RatingService.MAX_REVIEW_LENGTH);
            }
        });

        VBox content = new VBox(10, route, starRow, word, review, counter);
        content.setPadding(new Insets(14, 20, 4, 20));
        content.setPrefWidth(420);
        content.setAlignment(Pos.TOP_CENTER);
        counter.setMaxWidth(Double.MAX_VALUE);
        counter.setAlignment(Pos.CENTER_RIGHT);
        dialog.getDialogPane().setContent(content);

        return dialog.showAndWait()
                .filter(result -> result == submit)
                .map(result -> new Result(selected[0], review.getText()));
    }

    private static void paint(Button[] stars, int upTo, Label word) {
        for (int i = 0; i < stars.length; i++) {
            stars[i].getStyleClass().remove("star-on");
            if (i < upTo) {
                stars[i].getStyleClass().add("star-on");
            }
        }
        word.setText(WORDS[upTo]);
    }
}
