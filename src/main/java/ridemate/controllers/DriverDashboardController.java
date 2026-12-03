package ridemate.controllers;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import ridemate.App;
import ridemate.models.Driver;
import ridemate.models.Ride;
import ridemate.models.User;
import ridemate.services.ChatService;
import ridemate.services.NotAuthorizedException;
import ridemate.services.RideService;
import ridemate.services.SessionManager;
import ridemate.services.UserService;
import ridemate.utils.Dialogs;
import ridemate.utils.ListViews;
import ridemate.utils.RideCells;
import ridemate.utils.TimeUtil;
import ridemate.utils.Toast;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public class DriverDashboardController {

    private static final Logger LOG = Logger.getLogger(DriverDashboardController.class.getName());

    @FXML private Label greetingLabel;
    @FXML private Label vehicleLabel;
    @FXML private Label availabilityLabel;
    @FXML private Button availabilityButton;
    @FXML private Button messagesButton;

    @FXML private Label completedRidesLabel;
    @FXML private Label earningsLabel;
    @FXML private Label ratingLabel;
    @FXML private Label ratingCountLabel;

    @FXML private VBox activeRideCard;
    @FXML private Label activeRideLabel;
    @FXML private Label activeRideDetail;
    @FXML private Button completeButton;

    @FXML private ListView<Ride> requestList;
    @FXML private Label requestPlaceholder;
    @FXML private Button acceptButton;
    @FXML private Button rejectButton;
    @FXML private ListView<Ride> historyList;

    private final RideService rideService = RideService.getInstance();
    private final ChatService chatService = ChatService.getInstance();
    private final UserService userService = UserService.getInstance();

    private Driver driver;
    private Ride activeRide;
    private Timeline refreshTimeline;

    @FXML
    private void initialize() {
        User user = SessionManager.getCurrentUser();
        if (!(user instanceof Driver d)) {
            return;
        }
        driver = d;

        requestList.setCellFactory(view -> RideCells.rideCell(RideCells.Viewer.DRIVER));
        historyList.setCellFactory(view -> RideCells.rideCell(RideCells.Viewer.DRIVER));
        requestList.getSelectionModel().selectedItemProperty().addListener((obs, a, b) -> updateRequestButtons());

        refreshAll();

        refreshTimeline = new Timeline(new KeyFrame(Duration.seconds(3), e -> refreshAll()));
        refreshTimeline.setCycleCount(Animation.INDEFINITE);
        refreshTimeline.play();
    }

    // ------------------------------------------------------------------
    // Refreshing (all values come from the database)
    // ------------------------------------------------------------------

    private void refreshAll() {
        try {
            Driver fresh = userService.findDriver(driver.getUserId());
            if (fresh != null) {
                driver = fresh;
            }
            boolean online = rideService.getDriverAvailability(driver);
            activeRide = rideService.getActiveRide(driver);

            greetingLabel.setText("Welcome, " + driver.getName());
            vehicleLabel.setText(driver.getVehicleType() + "  ·  " + driver.getVehicleRegistration());

            completedRidesLabel.setText(String.valueOf(rideService.getCompletedRideCount(driver)));
            earningsLabel.setText("৳" + String.format(Locale.ROOT, "%.2f", rideService.getTotalEarnings(driver)));
            if (driver.getRatingCount() > 0) {
                ratingLabel.setText(String.format(Locale.ROOT, "%.1f ★", driver.getAverageRating()));
                ratingCountLabel.setText(driver.getRatingCount() + (driver.getRatingCount() == 1 ? " rating" : " ratings"));
            } else {
                ratingLabel.setText("Not rated yet");
                ratingCountLabel.setText("Ratings appear after passengers rate completed rides");
            }

            updateAvailabilityControls(online);
            updateActiveRide();

            List<Ride> requests = online && activeRide == null ? rideService.getPendingRidesForDriver(driver) : List.of();
            requestPlaceholder.setText(placeholderText(online));
            ListViews.refresh(requestList, requests, Ride::signature, Ride::getRideId);
            ListViews.refresh(historyList, rideService.getRidesForDriver(driver), Ride::signature, Ride::getRideId);
            updateRequestButtons();

            int unread = chatService.getTotalUnread(driver.getUserId());
            messagesButton.setText(unread > 0 ? "Messages (" + unread + ")" : "Messages");
        } catch (NotAuthorizedException e) {
            LOG.log(Level.INFO, "Driver session no longer valid", e);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Dashboard refresh failed", e);
        }
    }

    /** Explains why the request list is empty, including requests that are waiting while the driver is offline. */
    private String placeholderText(boolean online) {
        if (activeRide != null) {
            return "Finish your active ride to receive new requests.";
        }
        if (online) {
            return "No ride requests right now. New requests appear automatically.";
        }
        int waiting = rideService.getPendingRidesForDriver(driver).size();
        return waiting > 0
                ? waiting + (waiting == 1 ? " ride request is" : " ride requests are")
                    + " waiting for you.\nPress “Go online” (top right) to see and accept "
                    + (waiting == 1 ? "it." : "them.")
                : "You are offline. Press “Go online” (top right) to receive ride requests.";
    }

    private void updateAvailabilityControls(boolean online) {
        availabilityLabel.setText(online ? "● Online" : (activeRide != null ? "● On a ride" : "● Offline"));
        availabilityButton.setText(online ? "Go offline" : "Go online");
        availabilityButton.setDisable(activeRide != null);
    }

    private void updateActiveRide() {
        boolean has = activeRide != null;
        activeRideCard.setVisible(has);
        activeRideCard.setManaged(has);
        if (has) {
            activeRideLabel.setText(activeRide.getPickupLocation() + "  →  " + activeRide.getDestination());
            activeRideDetail.setText("Passenger: " + activeRide.getPassenger().getName()
                    + "   ·   " + activeRide.getVehicleType()
                    + "   ·   ৳" + String.format(Locale.ROOT, "%.2f", activeRide.getEstimatedFare())
                    + "   ·   requested " + TimeUtil.dateTime(activeRide.getRequestTime()));
        }
    }

    private void updateRequestButtons() {
        boolean selected = requestList.getSelectionModel().getSelectedItem() != null;
        acceptButton.setDisable(!selected);
        rejectButton.setDisable(!selected);
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    @FXML
    private void handleToggleAvailability() {
        try {
            boolean goOnline = !rideService.getDriverAvailability(driver);
            rideService.setDriverAvailability(driver, goOnline);
            Toast.success(goOnline ? "You are online and can receive requests."
                    : "You are offline. Direct booking requests sent to you were declined.");
        } catch (RuntimeException e) {
            reportFailure("Could not change availability", e);
        }
        refreshAll();
    }

    @FXML
    private void handleAcceptRide() {
        Ride ride = requestList.getSelectionModel().getSelectedItem();
        if (ride == null) {
            return;
        }
        try {
            if (rideService.acceptRide(ride, driver)) {
                Toast.success("Ride accepted. You can now chat with " + ride.getPassenger().getName() + ".");
            } else {
                Toast.info("That request is no longer available — another driver took it or it was cancelled.");
            }
        } catch (RuntimeException e) {
            reportFailure("Could not accept the ride", e);
        }
        refreshAll();
    }

    @FXML
    private void handleRejectRide() {
        Ride ride = requestList.getSelectionModel().getSelectedItem();
        if (ride == null) {
            return;
        }
        try {
            if (rideService.rejectRide(ride, driver)) {
                Toast.info(ride.isDirectRequest() || "REJECTED".equals(ride.getStatus())
                        ? "Booking declined." : "Request hidden. Other drivers can still accept it.");
            } else {
                Toast.info("That request is no longer pending.");
            }
        } catch (RuntimeException e) {
            reportFailure("Could not reject the ride", e);
        }
        refreshAll();
    }

    @FXML
    private void handleCompleteRide() {
        if (activeRide == null) {
            return;
        }
        if (!Dialogs.confirm("Complete ride", "Mark this ride as completed?",
                "The passenger will be able to rate you, and the chat becomes read-only.", "Complete ride", false)) {
            return;
        }
        try {
            if (rideService.completeRide(activeRide, driver)) {
                Toast.success("Ride completed. You are available for new requests.");
            } else {
                Toast.info("This ride can no longer be completed (it was cancelled).");
            }
        } catch (RuntimeException e) {
            reportFailure("Could not complete the ride", e);
        }
        refreshAll();
    }

    @FXML
    private void handleOpenActiveChat() {
        if (activeRide == null) {
            return;
        }
        String rideId = activeRide.getRideId();
        navigate(() -> App.showView("chat", (ChatController c) -> c.focusRide(rideId)));
    }

    @FXML
    private void openMessages() {
        navigate(() -> App.showView("chat"));
    }

    @FXML
    private void openProfile() {
        navigate(() -> App.showView("profile"));
    }

    @FXML
    private void handleLogout() {
        navigate(() -> {
            SessionManager.logout();
            App.showView("login");
        });
    }

    // ------------------------------------------------------------------

    @FunctionalInterface
    private interface Navigation {
        void go() throws IOException;
    }

    private void navigate(Navigation navigation) {
        if (refreshTimeline != null) {
            refreshTimeline.stop();
        }
        try {
            navigation.go();
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Navigation failed", e);
            Toast.error("Could not open that screen.");
            if (refreshTimeline != null) {
                refreshTimeline.play();
            }
        }
    }

    private void reportFailure(String title, RuntimeException e) {
        if (e instanceof IllegalArgumentException || e instanceof NotAuthorizedException) {
            Toast.error(e.getMessage());
        } else {
            LOG.log(Level.WARNING, title, e);
            Toast.error(title + ". Please try again.");
        }
    }
}
