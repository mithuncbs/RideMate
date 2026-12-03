package ridemate.controllers;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import ridemate.App;
import ridemate.models.Driver;
import ridemate.models.Rating;
import ridemate.models.User;
import ridemate.services.NotAuthorizedException;
import ridemate.services.RatingService;
import ridemate.services.SessionManager;
import ridemate.services.UserService;
import ridemate.utils.Avatar;
import ridemate.utils.RideCells;
import ridemate.utils.TimeUtil;
import ridemate.utils.Toast;
import ridemate.utils.Validation;

import java.io.IOException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Lets a passenger or driver edit their own details. Only the signed-in user's own record is ever touched. */
public class ProfileController {

    private static final Logger LOG = Logger.getLogger(ProfileController.class.getName());

    @FXML private StackPane avatarHolder;
    @FXML private Label nameLabel;
    @FXML private Label roleBadge;
    @FXML private Label verifiedBadge;
    @FXML private Label memberSinceLabel;
    @FXML private VBox ratingBox;
    @FXML private Label ratingLabel;
    @FXML private Label ratingCountLabel;

    @FXML private TextField nameField;
    @FXML private TextField phoneField;
    @FXML private TextField emailField;
    @FXML private VBox driverFields;
    @FXML private ComboBox<String> vehicleTypeBox;
    @FXML private TextField vehicleRegistrationField;
    @FXML private Label statusLabel;
    @FXML private Button saveButton;
    @FXML private Button resetButton;

    @FXML private VBox reviewsCard;
    @FXML private ListView<Rating> reviewList;

    private final UserService userService = UserService.getInstance();
    private final RatingService ratingService = RatingService.getInstance();
    private User user;

    @FXML
    private void initialize() {
        user = SessionManager.refresh();                  // always start from what is in the database
        if (user == null) {
            return;
        }
        vehicleTypeBox.getItems().setAll(Validation.VEHICLE_TYPES);
        reviewList.setCellFactory(view -> RideCells.reviewCell());

        boolean driver = user instanceof Driver;
        driverFields.setVisible(driver);
        driverFields.setManaged(driver);
        ratingBox.setVisible(driver);
        ratingBox.setManaged(driver);
        reviewsCard.setVisible(driver);
        reviewsCard.setManaged(driver);

        loadFields();
        refreshHeader();

        // Save is only enabled when something actually changed.
        nameField.textProperty().addListener((o, a, b) -> updateSaveState());
        phoneField.textProperty().addListener((o, a, b) -> updateSaveState());
        vehicleTypeBox.valueProperty().addListener((o, a, b) -> updateSaveState());
        vehicleRegistrationField.textProperty().addListener((o, a, b) -> updateSaveState());
        updateSaveState();
    }

    private void loadFields() {
        nameField.setText(user.getName());
        phoneField.setText(user.getPhone());
        emailField.setText(user.getEmail());
        if (user instanceof Driver driver) {
            vehicleTypeBox.setValue(driver.getVehicleType());
            vehicleRegistrationField.setText(driver.getVehicleRegistration());
        }
        statusLabel.setText("");
    }

    /** Header card (name, badges, rating) always mirrors the freshly loaded user. */
    private void refreshHeader() {
        avatarHolder.getChildren().setAll(Avatar.create(user.getInitials(), user.getUserId(), 68));
        nameLabel.setText(user.getName());
        roleBadge.setText(user.getRole().toUpperCase());
        verifiedBadge.getStyleClass().removeAll("badge-verified", "badge-unverified");
        verifiedBadge.getStyleClass().add(user.isVerified() ? "badge-verified" : "badge-unverified");
        verifiedBadge.setText(user.isVerified() ? "VERIFIED" : "NOT VERIFIED");
        var created = TimeUtil.parse(user.getCreatedAt());
        memberSinceLabel.setText(created == null ? "" : "Member since " + TimeUtil.day(created));

        if (user instanceof Driver driver) {
            if (driver.getRatingCount() > 0) {
                ratingLabel.setText(String.format(java.util.Locale.ROOT, "%.1f ★", driver.getAverageRating()));
                ratingCountLabel.setText(driver.getRatingCount() + (driver.getRatingCount() == 1 ? " rating" : " ratings"));
            } else {
                ratingLabel.setText("Not rated yet");
                ratingCountLabel.setText("");
            }
            List<Rating> reviews = ratingService.getReviewsForDriver(driver.getUserId(), 20);
            reviewList.getItems().setAll(reviews);
        }
    }

    private boolean hasChanges() {
        boolean changed = !nameField.getText().trim().equals(user.getName())
                || !phoneField.getText().trim().equals(user.getPhone());
        if (user instanceof Driver driver) {
            changed |= vehicleTypeBox.getValue() == null || !vehicleTypeBox.getValue().equals(driver.getVehicleType())
                    || !vehicleRegistrationField.getText().trim().equals(driver.getVehicleRegistration());
        }
        return changed;
    }

    private void updateSaveState() {
        boolean changed = hasChanges();
        saveButton.setDisable(!changed);
        resetButton.setDisable(!changed);
    }

    @FXML
    private void handleSave() {
        try {
            String type = user instanceof Driver ? vehicleTypeBox.getValue() : null;
            String registration = user instanceof Driver ? vehicleRegistrationField.getText() : null;
            User updated = userService.updateOwnProfile(user, nameField.getText(), phoneField.getText(), type, registration);

            SessionManager.login(updated);                // refresh the session object
            user = updated;
            loadFields();
            refreshHeader();
            updateSaveState();
            Toast.success("Profile updated.");
        } catch (IllegalArgumentException | NotAuthorizedException e) {
            showError(e.getMessage());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Profile update failed", e);
            showError("Could not save your profile. Please try again.");
        }
    }

    @FXML
    private void handleReset() {
        loadFields();
        updateSaveState();
    }

    private void showError(String message) {
        statusLabel.setText(message);
        Toast.error(message);
    }

    @FXML
    private void goBack() {
        try {
            App.showHome(SessionManager.getCurrentUser());
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not return to the dashboard", e);
            Toast.error("Could not return to the dashboard.");
        }
    }
}
