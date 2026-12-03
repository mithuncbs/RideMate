package ridemate.controllers;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import ridemate.App;
import ridemate.models.Admin;
import ridemate.models.User;
import ridemate.services.AuthService;
import ridemate.services.NotAuthorizedException;
import ridemate.services.SessionManager;

import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

public class LoginController {

    private static final Logger LOG = Logger.getLogger(LoginController.class.getName());

    @FXML private ToggleButton passengerToggle;
    @FXML private ToggleButton driverToggle;
    @FXML private TextField emailField;
    @FXML private PasswordField passwordField;
    @FXML private Label statusLabel;
    @FXML private Button loginButton;

    private final ToggleGroup roleGroup = new ToggleGroup();
    private String selectedRole = "Passenger";
    private final AuthService authService = AuthService.getInstance();

    @FXML
    private void initialize() {
        passengerToggle.setToggleGroup(roleGroup);
        driverToggle.setToggleGroup(roleGroup);
        passengerToggle.setSelected(true);
    }

    /** Pre-fills the email (after verification or registration) and shows a message. */
    public void prefill(String email, String message) {
        emailField.setText(email);
        passwordField.requestFocus();
        if (message != null) {
            showSuccess(message);
        }
    }

    @FXML
    private void selectPassenger() {
        selectedRole = "Passenger";
        statusLabel.setText("");
    }

    @FXML
    private void selectDriver() {
        selectedRole = "Driver";
        statusLabel.setText("");
    }

    @FXML
    private void handleLogin() {
        String email = emailField.getText().trim();
        String password = passwordField.getText();
        String role = selectedRole;

        if (email.isEmpty() || password.isEmpty()) {
            showError("Please enter your email and password.");
            return;
        }
        statusLabel.setText("");

        // Password hashing takes a moment, so it runs off the UI thread with a spinner on the button.
        ridemate.utils.AsyncUi.run(loginButton,
                () -> authService.login(email, password, role),
                this::onLoginResult,
                this::onLoginFailure);
    }

    private void onLoginResult(User user) {
        if (user == null) {
            showError("Invalid email, password, or account type.");
            return;
        }
        try {
            if (!user.isVerified() && !(user instanceof Admin)) {
                // Existing accounts created before verification existed land here once.
                App.showView("verify", (VerifyController c) -> c.init(user.getEmail(), null));
                return;
            }
            SessionManager.login(user);
            passwordField.clear();
            ridemate.utils.Toast.clear();
            App.showHome(user);
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open the next screen", e);
            showError("Could not open your dashboard.");
        }
    }

    private void onLoginFailure(Throwable error) {
        if (error instanceof NotAuthorizedException) {
            showError(error.getMessage());
        } else {
            LOG.log(Level.WARNING, "Login failed", error);
            showError("Sign in failed. Please try again.");
        }
    }

    private void showError(String message) {
        statusLabel.setStyle("-fx-text-fill: #dc3545;");
        statusLabel.setText(message);
    }

    private void showSuccess(String message) {
        statusLabel.setStyle("-fx-text-fill: #16a36a;");
        statusLabel.setText(message);
    }

    @FXML
    private void openRegister() {
        try {
            App.showView("register");
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open registration", e);
        }
    }
}
