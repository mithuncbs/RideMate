package ridemate.controllers;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.util.Duration;
import ridemate.App;
import ridemate.models.Driver;
import ridemate.models.FareRule;
import ridemate.models.Location;
import ridemate.models.Passenger;
import ridemate.models.PassengerStats;
import ridemate.models.Ride;
import ridemate.models.User;
import ridemate.services.ChatService;
import ridemate.services.FareService;
import ridemate.services.LocationService;
import ridemate.services.RatingService;
import ridemate.services.RideService;
import ridemate.services.SessionManager;
import ridemate.utils.Dialogs;
import ridemate.utils.ListViews;
import ridemate.utils.RatingDialog;
import ridemate.utils.RideCells;
import ridemate.utils.Toast;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public class PassengerDashboardController {

    private static final Logger LOG = Logger.getLogger(PassengerDashboardController.class.getName());

    @FXML private Label greetingLabel;
    @FXML private Label totalRidesLabel;
    @FXML private Label completedRidesLabel;
    @FXML private Label activeRidesLabel;
    @FXML private Label totalSpentLabel;
    @FXML private Button messagesButton;

    @FXML private ComboBox<String> pickupBox;
    @FXML private ComboBox<String> destinationBox;
    @FXML private ComboBox<String> vehicleBox;
    @FXML private Label fareLabel;
    @FXML private Label statusLabel;
    @FXML private Button requestButton;

    @FXML private ListView<Driver> driverList;
    @FXML private Label driverCountLabel;
    @FXML private Label driverPlaceholder;
    @FXML private Button bookDriverButton;

    @FXML private ListView<Ride> rideHistoryList;
    @FXML private Button chatButton;
    @FXML private Button rateButton;
    @FXML private Button cancelButton;
    @FXML private Label rideHintLabel;

    private final RideService rideService = RideService.getInstance();
    private final LocationService locationService = LocationService.getInstance();
    private final FareService fareService = FareService.getInstance();
    private final ChatService chatService = ChatService.getInstance();
    private final RatingService ratingService = RatingService.getInstance();

    private Passenger passenger;
    private Timeline refreshTimeline;

    @FXML
    private void initialize() {
        User user = SessionManager.getCurrentUser();
        if (!(user instanceof Passenger p)) {
            return;                                       // App.showView already blocks other roles
        }
        passenger = p;
        greetingLabel.setText("Hello, " + passenger.getName());

        pickupBox.getItems().setAll(locationNames());
        destinationBox.getItems().setAll(locationNames());
        for (FareRule rule : fareService.getAllFareRules()) {
            vehicleBox.getItems().add(rule.getVehicleType());
        }

        rideHistoryList.setCellFactory(view -> RideCells.rideCell(RideCells.Viewer.PASSENGER));
        driverList.setCellFactory(view -> RideCells.driverCell());
        rideHistoryList.getSelectionModel().selectedItemProperty().addListener((obs, a, b) -> updateRideButtons());
        driverList.getSelectionModel().selectedItemProperty().addListener((obs, a, b) -> updateDriverButton());
        vehicleBox.valueProperty().addListener((obs, a, b) -> {
            fareLabel.setText("Estimated fare: —");
            refreshDrivers();
        });
        pickupBox.valueProperty().addListener((obs, a, b) -> fareLabel.setText("Estimated fare: —"));
        destinationBox.valueProperty().addListener((obs, a, b) -> fareLabel.setText("Estimated fare: —"));

        refreshAll();

        refreshTimeline = new Timeline(new KeyFrame(Duration.seconds(3), e -> refreshAll()));
        refreshTimeline.setCycleCount(Animation.INDEFINITE);
        refreshTimeline.play();
    }

    private List<String> locationNames() {
        return locationService.getActiveLocations().stream().map(Location::getLocationName).toList();
    }

    // ------------------------------------------------------------------
    // Refreshing (all values come from the database)
    // ------------------------------------------------------------------

    private void refreshAll() {
        try {
            PassengerStats stats = rideService.getPassengerStats(passenger);
            totalRidesLabel.setText(String.valueOf(stats.totalRides()));
            completedRidesLabel.setText(String.valueOf(stats.completedRides()));
            activeRidesLabel.setText(String.valueOf(stats.activeRides()));
            totalSpentLabel.setText("৳" + String.format(Locale.ROOT, "%.2f", stats.totalSpent()));

            ListViews.refresh(rideHistoryList, rideService.getRidesForPassenger(passenger), Ride::signature, Ride::getRideId);
            refreshDrivers();
            updateRideButtons();

            int unread = chatService.getTotalUnread(passenger.getUserId());
            messagesButton.setText(unread > 0 ? "Messages (" + unread + ")" : "Messages");
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Dashboard refresh failed", e);
        }
    }

    private void refreshDrivers() {
        String vehicle = vehicleBox.getValue();
        List<Driver> drivers = rideService.getAvailableDrivers().stream()
                .filter(d -> vehicle == null || vehicle.equalsIgnoreCase(d.getVehicleType()))
                .toList();
        driverPlaceholder.setText(vehicle == null
                ? "No drivers are online right now."
                : "No " + vehicle + " drivers are online right now.");
        ListViews.refresh(driverList, drivers, d -> d.getUserId() + d.getRatingText() + d.getVehicleType(), Driver::getUserId);
        driverCountLabel.setText(drivers.isEmpty() ? "" : drivers.size() + " online");
        updateDriverButton();
    }

    private void updateDriverButton() {
        bookDriverButton.setDisable(driverList.getSelectionModel().getSelectedItem() == null);
    }

    private void updateRideButtons() {
        Ride ride = rideHistoryList.getSelectionModel().getSelectedItem();
        boolean cancellable = ride != null && ("REQUESTED".equals(ride.getStatus()) || "ACCEPTED".equals(ride.getStatus()));
        boolean rateable = ride != null && "COMPLETED".equals(ride.getStatus()) && ride.getDriver() != null && !ride.isRated();
        boolean hasChat = ride != null && ride.getDriver() != null
                && ("ACCEPTED".equals(ride.getStatus()) || "COMPLETED".equals(ride.getStatus()) || "CANCELLED".equals(ride.getStatus()));
        cancelButton.setDisable(!cancellable);
        rateButton.setDisable(!rateable);
        chatButton.setDisable(!hasChat);

        if (ride == null) {
            rideHintLabel.setText("Select a ride to cancel it, chat with the driver, or rate a completed trip.");
        } else if (ride.isRated()) {
            rideHintLabel.setText("You rated this ride " + RatingService.stars(ride.getRatedStars()) + " — each ride can be rated once.");
        } else if ("REQUESTED".equals(ride.getStatus())) {
            rideHintLabel.setText("Waiting for the driver to accept. You can cancel until then.");
        } else if ("ACCEPTED".equals(ride.getStatus())) {
            rideHintLabel.setText("Your driver is on the way. Use Open chat to talk to them.");
        } else if ("COMPLETED".equals(ride.getStatus())) {
            rideHintLabel.setText("Ride completed. Use Rate driver to leave your rating.");
        } else {
            rideHintLabel.setText("This ride is " + ride.getStatus().toLowerCase(Locale.ROOT) + ".");
        }
    }

    // ------------------------------------------------------------------
    // Booking
    // ------------------------------------------------------------------

    @FXML
    private void handleCalculateFare() {
        try {
            double fare = previewFare();
            fareLabel.setText("Estimated fare: ৳" + String.format(Locale.ROOT, "%.2f", fare));
            statusLabel.setText("");
        } catch (IllegalArgumentException e) {
            fareLabel.setText("Estimated fare: —");
            statusLabel.setText(e.getMessage());
        }
    }

    /** Preview only; the service recalculates the fare itself when the ride is created. */
    private double previewFare() {
        String pickupName = pickupBox.getValue();
        String destinationName = destinationBox.getValue();
        String vehicle = vehicleBox.getValue();
        if (pickupName == null || destinationName == null || vehicle == null) {
            throw new IllegalArgumentException("Choose pickup, destination and vehicle type first.");
        }
        if (pickupName.equals(destinationName)) {
            throw new IllegalArgumentException("Pickup and destination cannot be the same.");
        }
        Location pickup = locationService.findByName(pickupName);
        Location destination = locationService.findByName(destinationName);
        return fareService.calculateFare(pickup, destination, vehicle);
    }

    @FXML
    private void handleRequestRide() {
        try {
            previewFare();
            Ride ride = rideService.createRide(passenger, pickupBox.getValue(), destinationBox.getValue(), vehicleBox.getValue());
            Toast.success("Ride requested (৳" + String.format(Locale.ROOT, "%.2f", ride.getEstimatedFare())
                    + "). Waiting for a driver to accept.");
            statusLabel.setText("");
            refreshAll();
        } catch (RuntimeException e) {
            reportFailure("Could not request the ride", e);
        }
    }

    @FXML
    private void handleBookDriver() {
        Driver driver = driverList.getSelectionModel().getSelectedItem();
        if (driver == null) {
            Toast.info("Select a driver first.");
            return;
        }
        try {
            previewFare();
            Ride ride = rideService.createRideForDriver(passenger, driver,
                    pickupBox.getValue(), destinationBox.getValue(), vehicleBox.getValue());
            Toast.success("Booking sent to " + driver.getName() + " (৳"
                    + String.format(Locale.ROOT, "%.2f", ride.getEstimatedFare()) + "). You'll see their answer under My rides.");
            statusLabel.setText("");
            refreshAll();
        } catch (RuntimeException e) {
            reportFailure("Could not book this driver", e);
            refreshDrivers();
        }
    }

    // ------------------------------------------------------------------
    // Ride actions
    // ------------------------------------------------------------------

    @FXML
    private void handleCancelRide() {
        Ride ride = rideHistoryList.getSelectionModel().getSelectedItem();
        if (ride == null) {
            return;
        }
        boolean accepted = "ACCEPTED".equals(ride.getStatus());
        if (!Dialogs.confirm("Cancel ride", "Cancel this ride?",
                accepted ? "A driver has already accepted this ride. Cancelling will release them and make the chat read-only."
                        : "Your request will be withdrawn.",
                "Cancel ride", true)) {
            return;
        }
        try {
            if (rideService.cancelRide(ride, passenger)) {
                Toast.success("Ride cancelled.");
            } else {
                Toast.info("This ride can no longer be cancelled (its status just changed).");
            }
        } catch (RuntimeException e) {
            reportFailure("Could not cancel the ride", e);
        }
        refreshAll();
    }

    @FXML
    private void handleRateDriver() {
        Ride ride = rideHistoryList.getSelectionModel().getSelectedItem();
        if (ride == null || ride.getDriver() == null) {
            return;
        }
        RatingDialog.show(ride.getDriver().getName(), ride.getPickupLocation() + " → " + ride.getDestination())
                .ifPresent(result -> {
                    try {
                        ratingService.submitRating(passenger, ride.getRideId(), result.stars(), result.review());
                        Toast.success("Thanks! You rated " + ride.getDriver().getName() + " "
                                + RatingService.stars(result.stars()) + ".");
                    } catch (RuntimeException e) {
                        reportFailure("Could not save your rating", e);
                    }
                    refreshAll();
                });
    }

    @FXML
    private void handleOpenChat() {
        Ride ride = rideHistoryList.getSelectionModel().getSelectedItem();
        if (ride == null) {
            return;
        }
        if (chatService.findConversationForRide(ride.getRideId(), passenger.getUserId()) == null) {
            Toast.info("There is no chat for this ride.");
            return;
        }
        navigate(() -> App.showView("chat", (ChatController c) -> c.focusRide(ride.getRideId())));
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

    /** Stops the refresh timer before leaving, so a closed screen never keeps polling the database. */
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
        if (e instanceof IllegalArgumentException || e instanceof ridemate.services.NotAuthorizedException) {
            Toast.error(e.getMessage());
        } else {
            LOG.log(Level.WARNING, title, e);
            Toast.error(title + ". Please try again.");
        }
    }
}
