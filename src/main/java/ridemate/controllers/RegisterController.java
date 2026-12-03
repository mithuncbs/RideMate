package ridemate.controllers;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.VBox;
import ridemate.App;
import ridemate.services.AuthService;
import ridemate.services.VerificationService;
import ridemate.services.VerificationService.IssuedCode;
import ridemate.utils.AsyncUi;
import ridemate.utils.Validation;

import java.io.IOException;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

public class RegisterController {

    private static final Logger LOG = Logger.getLogger(RegisterController.class.getName());

    @FXML private ToggleButton passengerToggle;
    @FXML private ToggleButton driverToggle;
    @FXML private TextField nameField;
    @FXML private TextField emailField;
    @FXML private TextField phoneField;
    @FXML private PasswordField passwordField;
    @FXML private PasswordField confirmPasswordField;
    @FXML private VBox driverFields;
    @FXML private ComboBox<String> vehicleTypeBox;
    @FXML private TextField vehicleRegistrationField;
    @FXML private Label statusLabel;
    @FXML private Button registerButton;

    private final ToggleGroup roleGroup = new ToggleGroup();
    private String selectedRole = "Passenger";
    private final AuthService authService = AuthService.getInstance();

    @FXML
    private void initialize() {
        passengerToggle.setToggleGroup(roleGroup);
        driverToggle.setToggleGroup(roleGroup);
        passengerToggle.setSelected(true);

        vehicleTypeBox.getItems().addAll(Validation.VEHICLE_TYPES);

        driverFields.setVisible(false);
        driverFields.setManaged(false);
    }

    @FXML
    private void selectPassenger() {
        selectedRole = "Passenger";
        driverFields.setVisible(false);
        driverFields.setManaged(false);
        statusLabel.setText("");
    }

    @FXML
    private void selectDriver() {
        selectedRole = "Driver";
        driverFields.setVisible(true);
        driverFields.setManaged(true);
        statusLabel.setText("");
    }

    @FXML
    private void handleRegister() {
        String name = nameField.getText().trim();
        String email = emailField.getText().trim();
        String phone = phoneField.getText().trim();
        String password = passwordField.getText();
        String confirmPassword = confirmPasswordField.getText();
        boolean driver = selectedRole.equals("Driver");
        String vehicleType = vehicleTypeBox.getValue();
        String vehicleRegistration = vehicleRegistrationField.getText().trim();

        if (name.isEmpty() || email.isEmpty() || phone.isEmpty() || password.isEmpty() || confirmPassword.isEmpty()) {
            showError("Please complete all required fields.");
            return;
        }
        if (!password.equals(confirmPassword)) {
            showError("Passwords do not match.");
            return;
        }
        statusLabel.setText("");

        String userId = UUID.randomUUID().toString();

        // Hashing the password is slow by design, so registration runs in the background.
        AsyncUi.run(registerButton, () -> {
            if (driver) {
                authService.registerDriver(userId, name, email, phone, password, vehicleType, vehicleRegistration);
            } else {
                authService.registerPassenger(userId, name, email, phone, password);
            }
            // Registered accounts must be verified before they can sign in.
            return VerificationService.getInstance().issueCode(email);
        }, code -> openVerification(email, code), this::onFailure);
    }

    private void openVerification(String email, IssuedCode code) {
        try {
            App.showView("verify", (VerifyController c) -> c.init(email.toLowerCase(), code));
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open the verification screen", e);
            showError("Account created, but the verification screen could not be opened. Try signing in.");
        }
    }

    private void onFailure(Throwable error) {
        if (error instanceof IllegalArgumentException) {
            showError(error.getMessage());
        } else {
            LOG.log(Level.WARNING, "Registration failed", error);
            showError("Registration failed. Please try again.");
        }
    }

    private void showError(String message) {
        statusLabel.setStyle("-fx-text-fill: #dc3545;");
        statusLabel.setText(message);
    }

    @FXML
    private void goToLogin() {
        try {
            App.showView("login");
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open the login screen", e);
        }
    }
}
