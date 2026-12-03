package ridemate.utils;

import javafx.geometry.Pos;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;

/** Six single-digit boxes with auto-advance, backspace navigation and paste support. */
public class OtpInput extends HBox {

    private static final int LENGTH = 6;
    private final TextField[] boxes = new TextField[LENGTH];
    private boolean updating;

    @SuppressWarnings("this-escape")
    public OtpInput() {
        super(10);
        setAlignment(Pos.CENTER);
        for (int i = 0; i < LENGTH; i++) {
            final int index = i;
            TextField box = new TextField();
            box.getStyleClass().add("otp-box");
            box.setPrefWidth(48);
            box.setMaxWidth(48);
            box.setAlignment(Pos.CENTER);
            box.textProperty().addListener((obs, oldValue, newValue) -> onTextChanged(index, newValue));
            box.setOnKeyPressed(event -> {
                if (event.getCode() == KeyCode.BACK_SPACE && box.getText().isEmpty() && index > 0) {
                    boxes[index - 1].clear();
                    boxes[index - 1].requestFocus();
                } else if (event.getCode() == KeyCode.LEFT && index > 0) {
                    boxes[index - 1].requestFocus();
                } else if (event.getCode() == KeyCode.RIGHT && index < LENGTH - 1) {
                    boxes[index + 1].requestFocus();
                }
            });
            boxes[i] = box;
            getChildren().add(box);
        }
    }

    private void onTextChanged(int index, String newValue) {
        if (updating) {
            return;
        }
        String digits = newValue == null ? "" : newValue.replaceAll("\\D", "");
        updating = true;
        try {
            if (digits.length() <= 1) {
                if (!digits.equals(newValue)) {
                    boxes[index].setText(digits);
                }
                if (digits.length() == 1 && index < LENGTH - 1) {
                    boxes[index + 1].requestFocus();
                }
            } else {
                // Several digits arrived at once (paste, or typing over a filled box): spread them out.
                boxes[index].setText(digits.substring(0, 1));
                int target = index;
                for (int i = 1; i < digits.length() && index + i < LENGTH; i++) {
                    target = index + i;
                    boxes[target].setText(digits.substring(i, i + 1));
                }
                boxes[Math.min(LENGTH - 1, target + (target < LENGTH - 1 ? 1 : 0))].requestFocus();
            }
        } finally {
            updating = false;
        }
    }

    /** The digits entered so far (may be shorter than 6). */
    public String getCode() {
        StringBuilder code = new StringBuilder();
        for (TextField box : boxes) {
            code.append(box.getText());
        }
        return code.toString();
    }

    public void clear() {
        updating = true;
        try {
            for (TextField box : boxes) {
                box.clear();
            }
        } finally {
            updating = false;
        }
        boxes[0].requestFocus();
    }

    public void focusFirst() {
        boxes[0].requestFocus();
    }

    public void setLocked(boolean locked) {
        for (TextField box : boxes) {
            box.setDisable(locked);
        }
    }

    /** Test hook: types a code as if the user had entered it. */
    public void setCode(String code) {
        for (int i = 0; i < LENGTH; i++) {
            boxes[i].setText(i < code.length() ? code.substring(i, i + 1) : "");
        }
    }
}
