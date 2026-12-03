package ridemate.utils;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import ridemate.models.Driver;
import ridemate.models.Rating;
import ridemate.models.Ride;
import ridemate.services.RatingService;

import java.util.Locale;

/** Cell renderers for ride, driver and review lists. */
public final class RideCells {

    /** Who is looking at the ride; decides which person is shown on the third line. */
    public enum Viewer { PASSENGER, DRIVER }

    private RideCells() {
    }

    public static ListCell<Ride> rideCell(Viewer viewer) {
        return new AnimatedListCell<>() {
            @Override
            protected String key(Ride ride) {
                return ride.signature();
            }

            @Override
            protected Node build(Ride ride) {
                Label route = new Label(ride.getPickupLocation() + "  →  " + ride.getDestination());
                route.getStyleClass().add("cell-title");

                Label details = new Label(ride.getVehicleType() + "  ·  ৳"
                        + String.format(Locale.ROOT, "%.2f", ride.getEstimatedFare())
                        + "  ·  " + TimeUtil.dateTime(ride.getRequestTime()));
                details.getStyleClass().add("cell-sub");

                Label person = new Label(personLine(ride, viewer));
                person.getStyleClass().add("cell-meta");

                VBox text = new VBox(3, route, details, person);
                HBox.setHgrow(text, Priority.ALWAYS);

                Label status = badge(ride.getStatus());
                VBox right = new VBox(6, status);
                right.setAlignment(Pos.TOP_RIGHT);
                if (ride.isDirectRequest() && viewer == Viewer.DRIVER) {
                    Label direct = new Label("DIRECT BOOKING");
                    direct.getStyleClass().addAll("badge", "badge-direct");
                    right.getChildren().add(direct);
                }
                if (ride.isRated()) {
                    Label rated = new Label("Rated " + RatingService.stars(ride.getRatedStars()));
                    rated.getStyleClass().add("cell-rated");
                    right.getChildren().add(rated);
                } else if (viewer == Viewer.PASSENGER && "COMPLETED".equals(ride.getStatus()) && ride.getDriver() != null) {
                    Label pending = new Label("Not rated yet");
                    pending.getStyleClass().add("cell-meta");
                    right.getChildren().add(pending);
                }

                HBox row = new HBox(12, text, right);
                row.setAlignment(Pos.TOP_LEFT);
                return row;
            }
        };
    }

    private static String personLine(Ride ride, Viewer viewer) {
        if (viewer == Viewer.DRIVER) {
            return "Passenger: " + ride.getPassenger().getName();
        }
        Driver driver = ride.getDriver();
        if (driver == null) {
            return "Waiting for any driver to accept…";
        }
        if ("REQUESTED".equals(ride.getStatus())) {
            return "Booking request sent to " + driver.getName();
        }
        return "Driver: " + driver.getName() + "  ·  " + driver.getVehicleRegistration() + "  ·  " + driver.getRatingText();
    }

    public static Label badge(String status) {
        Label badge = new Label(status);
        badge.getStyleClass().addAll("badge", "badge-" + status.toLowerCase(Locale.ROOT));
        return badge;
    }

    public static ListCell<Driver> driverCell() {
        return new AnimatedListCell<>() {
            @Override
            protected String key(Driver driver) {
                return driver.getUserId() + driver.getRatingText() + driver.getVehicleType();
            }

            @Override
            protected Node build(Driver driver) {
                Node avatar = Avatar.create(driver.getInitials(), driver.getUserId(), 40);

                Label name = new Label(driver.getName());
                name.getStyleClass().add("cell-title");
                Label vehicle = new Label(driver.getVehicleType() + "  ·  " + driver.getVehicleRegistration());
                vehicle.getStyleClass().add("cell-sub");
                Label rating = new Label(driver.getRatingText());
                rating.getStyleClass().add(driver.getRatingCount() > 0 ? "cell-rating" : "cell-meta");

                VBox text = new VBox(2, name, vehicle, rating);
                Region spacer = new Region();
                HBox.setHgrow(spacer, Priority.ALWAYS);

                Label online = new Label("ONLINE");
                online.getStyleClass().addAll("badge", "badge-completed");

                HBox row = new HBox(12, avatar, text, spacer, online);
                row.setAlignment(Pos.CENTER_LEFT);
                return row;
            }
        };
    }

    public static ListCell<Rating> reviewCell() {
        return new AnimatedListCell<>() {
            @Override
            protected String key(Rating rating) {
                return String.valueOf(rating.ratingId());
            }

            @Override
            protected Node build(Rating rating) {
                Label stars = new Label(RatingService.stars(rating.stars()));
                stars.getStyleClass().add("cell-rating");
                Label who = new Label(rating.passengerName() + "  ·  " + TimeUtil.day(rating.createdAt()));
                who.getStyleClass().add("cell-meta");
                HBox top = new HBox(10, stars, who);
                top.setAlignment(Pos.CENTER_LEFT);

                VBox box = new VBox(4, top);
                if (rating.review() != null) {
                    Label review = new Label(rating.review());
                    review.setWrapText(true);
                    review.getStyleClass().add("cell-sub");
                    box.getChildren().add(review);
                }
                box.setPadding(new Insets(2, 0, 2, 0));
                return box;
            }
        };
    }
}
