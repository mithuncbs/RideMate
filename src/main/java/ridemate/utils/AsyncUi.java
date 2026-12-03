package ridemate.utils;

import javafx.concurrent.Task;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ProgressIndicator;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs slow work (password hashing takes a noticeable fraction of a second) off the JavaFX thread
 * and shows a spinner in the button meanwhile, so the window never appears frozen.
 */
public final class AsyncUi {

    private AsyncUi() {
    }

    public static <T> void run(Button button, Supplier<T> work, Consumer<T> onSuccess, Consumer<Throwable> onError) {
        Node previousGraphic = button == null ? null : button.getGraphic();
        ContentDisplay previousDisplay = button == null ? null : button.getContentDisplay();
        if (button != null) {
            ProgressIndicator spinner = new ProgressIndicator();
            spinner.setPrefSize(16, 16);
            spinner.setMaxSize(16, 16);
            button.setGraphic(spinner);
            button.setContentDisplay(ContentDisplay.LEFT);
            button.setDisable(true);
        }

        Task<T> task = new Task<>() {
            @Override
            protected T call() {
                return work.get();
            }
        };
        task.setOnSucceeded(e -> {
            restore(button, previousGraphic, previousDisplay);
            onSuccess.accept(task.getValue());
        });
        task.setOnFailed(e -> {
            restore(button, previousGraphic, previousDisplay);
            onError.accept(task.getException());
        });

        Thread thread = new Thread(task, "ridemate-async");
        thread.setDaemon(true);
        thread.start();
    }

    private static void restore(Button button, Node graphic, ContentDisplay display) {
        if (button != null) {
            button.setGraphic(graphic);
            button.setContentDisplay(display);
            button.setDisable(false);
        }
    }
}
