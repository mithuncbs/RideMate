package ridemate.controllers;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import ridemate.App;
import ridemate.services.VerificationService;
import ridemate.services.VerificationService.IssuedCode;
import ridemate.services.VerificationService.Status;
import ridemate.services.VerificationService.VerificationException;
import ridemate.utils.OtpInput;
import ridemate.utils.Toast;

import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Six-digit OTP screen. All rules (expiry, attempt limit, cooldown, one-time use) are enforced by
 * {@link VerificationService}; this controller only displays them.
 */
public class VerifyController {

    private static final Logger LOG = Logger.getLogger(VerifyController.class.getName());

    @FXML private Label subtitle;
    @FXML private VBox demoBox;
    @FXML private Label demoHint;
    @FXML private Label demoCode;
    @FXML private HBox otpHolder;
    @FXML private Label countdownLabel;
    @FXML private Label attemptsLabel;
    @FXML private Label statusLabel;
    @FXML private Button verifyButton;
    @FXML private Button resendButton;

    private final VerificationService service = VerificationService.getInstance();
    private final OtpInput otpInput = new OtpInput();
    private Timeline ticker;
    private String email;

    @FXML
    private void initialize() {
        otpHolder.getChildren().add(otpInput);
        ticker = new Timeline(new KeyFrame(Duration.seconds(1), e -> refreshStatus()));
        ticker.setCycleCount(Animation.INDEFINITE);
    }

    /**
     * Called by the screen that navigated here.
     *
     * @param issued the code that was just generated (registration), or null when arriving from the
     *               login screen, in which case a new code is generated here if the cooldown allows.
     */
    public void init(String email, IssuedCode issued) {
        this.email = email;
        subtitle.setText("We need to verify " + email + " before you can sign in.");

        IssuedCode code = issued;
        if (code == null) {
            try {
                code = service.issueCode(email);
            } catch (VerificationException e) {
                handleIssueFailure(e);
            }
        }
        showCode(code);
        refreshStatus();
        ticker.play();
        otpInput.focusFirst();
    }

    private void showCode(IssuedCode code) {
        boolean demo = VerificationService.isDemoModeEnabled();
        demoBox.setVisible(demo);
        demoBox.setManaged(demo);
        if (!demo) {
            return;
        }
        if (code != null) {
            demoHint.setText("Your demo verification code is:");
            demoCode.setText(code.code().substring(0, 3) + " " + code.code().substring(3));
        } else {
            demoHint.setText("A code was generated moments ago. For safety it is shown only once — "
                    + "use “Resend code” when the timer allows to get a new one.");
            demoCode.setText("");
        }
    }

    private void handleIssueFailure(VerificationException e) {
        switch (e.getReason()) {
            case ALREADY_VERIFIED -> {
                Toast.info("This account is already verified. Please sign in.");
                backToLogin();
            }
            case COOLDOWN -> setStatus("", false);
            default -> setStatus(e.getMessage(), true);
        }
    }

    @FXML
    private void handleVerify() {
        try {
            service.verify(email, otpInput.getCode());
        } catch (VerificationException e) {
            setStatus(e.getMessage(), true);
            switch (e.getReason()) {
                case ALREADY_VERIFIED -> {
                    stop();
                    goToLogin("This account is already verified. Please sign in.");
                    return;
                }
                case INCORRECT -> otpInput.clear();
                default -> { /* expired / too many attempts: the ticker updates the screen state */ }
            }
            refreshStatus();
            return;
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Verification failed", e);
            setStatus("Verification failed. Please try again.", true);
            return;
        }
        stop();
        goToLogin("Account verified! You can now sign in.");
    }

    @FXML
    private void handleResend() {
        try {
            IssuedCode code = service.issueCode(email);
            showCode(code);
            otpInput.clear();
            setStatus("A new code was generated. Any earlier code no longer works.", false);
        } catch (VerificationException e) {
            if (e.getReason() == VerificationException.Reason.ALREADY_VERIFIED) {
                stop();
                goToLogin("This account is already verified. Please sign in.");
                return;
            }
            setStatus(e.getMessage(), true);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not resend the code", e);
            setStatus("Could not create a new code. Please try again.", true);
        }
        refreshStatus();
    }

    private void refreshStatus() {
        Status status = service.getStatus(email);

        otpInput.setLocked(!status.hasActiveCode());
        verifyButton.setDisable(!status.hasActiveCode());

        countdownLabel.getStyleClass().removeAll("countdown", "countdown-expired");
        if (status.hasActiveCode()) {
            long minutes = status.secondsUntilExpiry() / 60;
            long seconds = status.secondsUntilExpiry() % 60;
            countdownLabel.setText(String.format("Code expires in %02d:%02d", minutes, seconds));
            countdownLabel.getStyleClass().add("countdown");
            attemptsLabel.setText("Attempts remaining: " + status.attemptsRemaining());
        } else if (status.secondsUntilExpiry() > 0 && status.attemptsRemaining() == 0) {
            countdownLabel.setText("Too many incorrect attempts");
            countdownLabel.getStyleClass().add("countdown-expired");
            attemptsLabel.setText("Attempts remaining: 0");
        } else {
            boolean everIssued = status.secondsUntilResend() > 0 || status.attemptsRemaining() > 0;
            countdownLabel.setText(everIssued ? "Code expired" : "No active code");
            countdownLabel.getStyleClass().add("countdown-expired");
            attemptsLabel.setText("");
        }

        boolean canResend = status.secondsUntilResend() <= 0;
        resendButton.setDisable(!canResend);
        resendButton.setText(canResend ? "Resend code" : "Resend in " + status.secondsUntilResend() + "s");
    }

    private void setStatus(String message, boolean error) {
        statusLabel.getStyleClass().removeAll("error-text", "success-text");
        statusLabel.getStyleClass().add(error ? "error-text" : "success-text");
        statusLabel.setText(message);
    }

    private void stop() {
        if (ticker != null) {
            ticker.stop();
        }
    }

    private void goToLogin(String message) {
        try {
            App.showView("login", (LoginController c) -> c.prefill(email, message));
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open the login screen", e);
        }
    }

    @FXML
    private void backToLogin() {
        stop();
        try {
            App.showView("login");
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open the login screen", e);
        }
    }
}
