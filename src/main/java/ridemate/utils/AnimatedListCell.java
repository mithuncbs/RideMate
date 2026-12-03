package ridemate.utils;

import javafx.scene.Node;
import javafx.scene.control.ListCell;

/**
 * A list row built from a graphic. The row fades in only when its content actually changes,
 * so the 3-second refresh timers do not make unchanged rows flicker.
 */
public abstract class AnimatedListCell<T> extends ListCell<T> {

    private String previousKey;

    @SuppressWarnings("this-escape")
    protected AnimatedListCell() {
        // Let the ListView decide the width so wrapped labels wrap instead of forcing a horizontal scrollbar.
        setPrefWidth(0);
    }

    /** Builds the row's content. */
    protected abstract Node build(T item);

    /** Anything that, when changed, should replay the appearance animation. */
    protected abstract String key(T item);

    @Override
    protected void updateItem(T item, boolean empty) {
        super.updateItem(item, empty);
        if (empty || item == null) {
            setText(null);
            setGraphic(null);
            previousKey = null;
            return;
        }
        setText(null);
        setGraphic(build(item));
        String key = key(item);
        if (!key.equals(previousKey)) {
            AnimationUtils.fadeIn(this, 220);
        }
        previousKey = key;
    }
}
