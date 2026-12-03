package ridemate.utils;

import javafx.collections.FXCollections;
import javafx.scene.control.ListView;

import java.util.List;
import java.util.function.Function;

/** Helpers for lists that are refreshed by a timer. */
public final class ListViews {

    private ListViews() {
    }

    /**
     * Replaces the list contents only if something changed (compared with {@code changeKey}), and keeps
     * the user's selection (matched with {@code identity}).
     * Without this, every 3-second refresh would clear the selection and replay row animations.
     */
    public static <T> void refresh(ListView<T> listView, List<T> latest,
                                   Function<T, String> changeKey, Function<T, String> identity) {
        List<T> current = listView.getItems();
        boolean same = current.size() == latest.size();
        for (int i = 0; same && i < latest.size(); i++) {
            same = changeKey.apply(current.get(i)).equals(changeKey.apply(latest.get(i)));
        }
        if (same) {
            return;
        }

        // The selection is tracked by identity (e.g. ride id), so a status change keeps the row selected.
        T selected = listView.getSelectionModel().getSelectedItem();
        String selectedId = selected == null ? null : identity.apply(selected);
        listView.setItems(FXCollections.observableArrayList(latest));
        if (selectedId != null) {
            for (T item : latest) {
                if (identity.apply(item).equals(selectedId)) {
                    listView.getSelectionModel().select(item);
                    break;
                }
            }
        }
    }
}
