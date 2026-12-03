package ridemate.controllers;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import ridemate.App;
import ridemate.models.AdminStats;
import ridemate.models.AuditEntry;
import ridemate.models.Driver;
import ridemate.models.FareRule;
import ridemate.models.Location;
import ridemate.models.User;
import ridemate.services.AdminService;
import ridemate.services.AdminService.StatusFilter;
import ridemate.services.FareService;
import ridemate.services.LocationService;
import ridemate.services.NotAuthorizedException;
import ridemate.services.SessionManager;
import ridemate.utils.AnimationUtils;
import ridemate.utils.Dialogs;
import ridemate.utils.TimeUtil;
import ridemate.utils.Toast;
import ridemate.utils.Validation;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Administrator dashboard. Every service call passes the signed-in administrator's id; the services
 * re-check the ADMIN role in the database, so this controller is never the only line of defence.
 */
public class AdminController {

    private static final Logger LOG = Logger.getLogger(AdminController.class.getName());

    @FXML private Label adminNameLabel;
    @FXML private FlowPane overviewPane;
    @FXML private VBox passengersPane;
    @FXML private VBox driversPane;
    @FXML private VBox auditPane;

    @FXML private TextField locationNameField;
    @FXML private TextField distanceField;
    @FXML private ListView<Location> locationListView;

    @FXML private ComboBox<String> vehicleBox;
    @FXML private TextField baseFareField;
    @FXML private TextField perKmField;
    @FXML private TextField minimumFareField;
    @FXML private TextField multiplierField;
    @FXML private Label statusLabel;

    private final AdminService adminService = AdminService.getInstance();
    private final LocationService locationService = LocationService.getInstance();
    private final FareService fareService = FareService.getInstance();

    private String adminId;
    private UserPanel passengerPanel;
    private UserPanel driverPanel;
    private TableView<AuditEntry> auditTable;
    private Timeline refreshTimeline;
    private String overviewSignature = "";

    @FXML
    private void initialize() {
        User admin = SessionManager.getCurrentUser();
        if (admin == null || !"ADMIN".equals(admin.getRoleCode())) {
            return;                                       // App.showView never loads this screen for other roles
        }
        adminId = admin.getUserId();
        adminNameLabel.setText(admin.getName());

        passengerPanel = new UserPanel("PASSENGER");
        driverPanel = new UserPanel("DRIVER");
        passengersPane.getChildren().add(passengerPanel.root);
        driversPane.getChildren().add(driverPanel.root);
        buildAuditTab();

        vehicleBox.getItems().addAll(Validation.VEHICLE_TYPES);
        vehicleBox.setValue(Validation.VEHICLE_TYPES.get(0));
        vehicleBox.setOnAction(event -> loadFareRule());
        locationListView.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
            if (selected != null) {
                locationNameField.setText(selected.getLocationName());
                distanceField.setText(String.valueOf(selected.getDistanceFromBase()));
            }
        });
        locationListView.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Location location, boolean empty) {
                super.updateItem(location, empty);
                setText(empty || location == null ? null
                        : location.getLocationName() + "   ·   " + location.getDistanceFromBase() + " km   ·   "
                        + (location.isActive() ? "Active" : "Inactive"));
            }
        });

        refreshLocations();
        loadFareRule();
        refreshAll();

        refreshTimeline = new Timeline(new KeyFrame(Duration.seconds(5), e -> refreshAll()));
        refreshTimeline.setCycleCount(Animation.INDEFINITE);
        refreshTimeline.play();
    }

    // ------------------------------------------------------------------
    // Refreshing
    // ------------------------------------------------------------------

    private void refreshAll() {
        try {
            refreshOverview();
            passengerPanel.refresh();
            driverPanel.refresh();
            refreshAudit();
        } catch (NotAuthorizedException e) {
            LOG.log(Level.WARNING, "Administrator session is no longer valid", e);
            logout();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Admin refresh failed", e);
        }
    }

    private void refreshOverview() {
        AdminStats s = adminService.getStats(adminId);
        String signature = s.toString();
        if (signature.equals(overviewSignature)) {
            return;
        }
        overviewSignature = signature;
        overviewPane.getChildren().setAll(
                statCard("PASSENGERS", String.valueOf(s.passengers()), s.activePassengers() + " active"),
                statCard("DRIVERS", String.valueOf(s.drivers()), s.activeDrivers() + " active · " + s.driversAvailable() + " online"),
                statCard("VERIFIED ACCOUNTS", String.valueOf(s.verifiedUsers()), "of " + (s.passengers() + s.drivers()) + " users"),
                statCard("TOTAL RIDES", String.valueOf(s.totalRides()), s.ridesRequested() + " requested · " + s.ridesAccepted() + " in progress"),
                statCard("COMPLETED RIDES", String.valueOf(s.ridesCompleted()), s.ridesCancelled() + " cancelled · " + s.ridesRejected() + " rejected"),
                statCard("COMPLETED FARE TOTAL", "৳" + String.format(Locale.ROOT, "%.2f", s.completedFareTotal()), "sum of completed rides"),
                statCard("RATINGS SUBMITTED", String.valueOf(s.totalRatings()), s.totalRatings() == 0 ? "none yet" : "from passengers"));
        AnimationUtils.installInteractions(overviewPane);
    }

    private VBox statCard(String label, String value, String note) {
        Label l = new Label(label);
        l.getStyleClass().add("stat-label");
        Label v = new Label(value);
        v.getStyleClass().add("stat-value");
        Label n = new Label(note);
        n.getStyleClass().add("muted-text");
        VBox card = new VBox(4, l, v, n);
        card.getStyleClass().addAll("stat-card", "hover-lift");
        card.setPrefWidth(236);
        return card;
    }

    private void refreshAudit() {
        List<AuditEntry> entries = adminService.getAuditLog(adminId, 200);
        if (!entries.equals(auditTable.getItems())) {
            auditTable.setItems(FXCollections.observableArrayList(entries));
        }
    }

    private void buildAuditTab() {
        auditTable = new TableView<>();
        auditTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        auditTable.getColumns().add(column("TIME", e -> TimeUtil.dateTime(e.createdAt()), 150));
        auditTable.getColumns().add(column("ADMIN", AuditEntry::adminName, 140));
        auditTable.getColumns().add(column("ACTION", AuditEntry::action, 160));
        auditTable.getColumns().add(column("TARGET USER", e -> e.targetName() == null ? "—" : e.targetName(), 150));
        auditTable.getColumns().add(column("DETAILS", e -> e.details() == null ? "" : e.details(), 400));
        auditTable.setPlaceholder(new Label("No administrative actions have been recorded yet."));
        VBox.setVgrow(auditTable, Priority.ALWAYS);

        Label note = new Label("Administrative changes to accounts, locations and fare rules are recorded here.");
        note.getStyleClass().add("muted-text");
        auditPane.getChildren().addAll(note, auditTable);
    }

    private static <T> TableColumn<T, String> column(String title, Function<T, String> value, double width) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new javafx.beans.property.SimpleStringProperty(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }

    // ------------------------------------------------------------------
    // Passenger / driver management panel
    // ------------------------------------------------------------------

    /** One reusable management section (search, status filter, table, actions) for a single role. */
    private final class UserPanel {

        private final String role;
        private final boolean driversPanel;
        private final VBox root = new VBox(12);
        private final TableView<User> table = new TableView<>();
        private final TextField search = new TextField();
        private final ComboBox<String> statusFilter = new ComboBox<>();
        private final Label countLabel = new Label();
        private final Button detailsButton = new Button("View details");
        private final Button editButton = new Button("Edit");
        private final Button activateButton = new Button("Activate");
        private final Button deactivateButton = new Button("Deactivate");
        private String signature = "";

        UserPanel(String role) {
            this.role = role;
            this.driversPanel = "DRIVER".equals(role);

            search.setPromptText(driversPanel ? "Search by name, email, phone, ID or registration"
                    : "Search by name, email, phone or ID");
            search.setPrefWidth(380);
            statusFilter.getItems().addAll("All statuses", "Active only", "Inactive only");
            statusFilter.setValue("All statuses");
            Button reload = new Button("Refresh");
            reload.getStyleClass().add("button-ghost");
            countLabel.getStyleClass().add("muted-text");
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            HBox toolbar = new HBox(10, search, statusFilter, reload, spacer, countLabel);
            toolbar.setAlignment(Pos.CENTER_LEFT);

            buildColumns();
            table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
            Label placeholder = new Label();
            table.setPlaceholder(placeholder);
            VBox.setVgrow(table, Priority.ALWAYS);

            detailsButton.getStyleClass().add("button-accent");
            editButton.getStyleClass().add("button-accent");
            activateButton.getStyleClass().add("button-success");
            deactivateButton.getStyleClass().add("button-danger");
            HBox actions = new HBox(10, detailsButton, editButton, new Region(), activateButton, deactivateButton);
            actions.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(actions.getChildren().get(2), Priority.ALWAYS);

            root.getChildren().addAll(toolbar, table, actions);
            AnimationUtils.installInteractions(root);

            search.textProperty().addListener((o, a, b) -> refresh());
            statusFilter.valueProperty().addListener((o, a, b) -> refresh());
            reload.setOnAction(e -> refresh());
            table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateButtons());
            detailsButton.setOnAction(e -> showDetails());
            editButton.setOnAction(e -> showEditDialog());
            activateButton.setOnAction(e -> changeStatus(true));
            deactivateButton.setOnAction(e -> changeStatus(false));
            updateButtons();
            placeholder.setText("No " + (driversPanel ? "drivers" : "passengers") + " match.");
        }

        private void buildColumns() {
            table.getColumns().add(column("USER ID", u -> u.getUserId().length() > 8 ? u.getUserId().substring(0, 8) + "…" : u.getUserId(), 80));
            table.getColumns().add(column("NAME", User::getName, 130));
            table.getColumns().add(column("EMAIL", User::getEmail, 230));
            table.getColumns().add(column("PHONE", User::getPhone, 110));
            if (driversPanel) {
                table.getColumns().add(column("VEHICLE", u -> ((Driver) u).getVehicleType(), 80));
                table.getColumns().add(column("REGISTRATION", u -> ((Driver) u).getVehicleRegistration(), 110));
                table.getColumns().add(column("AVAILABILITY", u -> ((Driver) u).isAvailable() ? "Online" : "Offline", 95));
                table.getColumns().add(column("RATING", u -> compactRating((Driver) u), 105));
            }
            table.getColumns().add(badgeColumn("STATUS", u -> u.isActive() ? "Active" : "Inactive",
                    u -> u.isActive() ? "badge-active" : "badge-inactive", 90));
            table.getColumns().add(badgeColumn("VERIFIED", u -> u.isVerified() ? "Verified" : "Not verified",
                    u -> u.isVerified() ? "badge-verified" : "badge-unverified", 110));
            table.getColumns().add(column("REGISTERED", u -> {
                var created = TimeUtil.parse(u.getCreatedAt());
                return created == null ? "—" : TimeUtil.day(created);
            }, 118));
        }

        private String compactRating(Driver driver) {
            return driver.getRatingCount() == 0 ? "Not rated yet"
                    : String.format(Locale.ROOT, "%.1f ★ (%d)", driver.getAverageRating(), driver.getRatingCount());
        }

        private TableColumn<User, String> badgeColumn(String title, Function<User, String> text,
                                                      Function<User, String> styleClass, double width) {
            TableColumn<User, String> col = column(title, text, width);
            col.setCellFactory(c -> new TableCell<>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    if (empty || item == null || getTableRow() == null || getTableRow().getItem() == null) {
                        setGraphic(null);
                        setText(null);
                        return;
                    }
                    Label badge = new Label(item.toUpperCase(Locale.ROOT));
                    badge.getStyleClass().addAll("badge", styleClass.apply(getTableRow().getItem()));
                    setGraphic(badge);
                    setText(null);
                }
            });
            return col;
        }

        void refresh() {
            StatusFilter filter = switch (statusFilter.getValue()) {
                case "Active only" -> StatusFilter.ACTIVE;
                case "Inactive only" -> StatusFilter.INACTIVE;
                default -> StatusFilter.ALL;
            };
            List<User> users = adminService.listUsers(adminId, role, search.getText(), filter);

            StringBuilder sig = new StringBuilder();
            for (User u : users) {
                sig.append(u.getUserId()).append(u.getName()).append(u.getPhone()).append(u.isActive()).append(u.isVerified());
                if (u instanceof Driver d) {
                    sig.append(d.isAvailable()).append(d.getVehicleType()).append(d.getVehicleRegistration()).append(d.getRatingText());
                }
                sig.append(';');
            }
            countLabel.setText(users.size() + (users.size() == 1 ? " account" : " accounts"));
            if (sig.toString().equals(signature)) {
                return;                                   // unchanged: no redraw
            }
            signature = sig.toString();

            User selected = table.getSelectionModel().getSelectedItem();
            String selectedId = selected == null ? null : selected.getUserId();
            table.setItems(FXCollections.observableArrayList(users));
            if (selectedId != null) {
                for (User u : users) {
                    if (u.getUserId().equals(selectedId)) {
                        table.getSelectionModel().select(u);
                    }
                }
            }
            updateButtons();
        }

        private void updateButtons() {
            User selected = table.getSelectionModel().getSelectedItem();
            detailsButton.setDisable(selected == null);
            editButton.setDisable(selected == null);
            activateButton.setDisable(selected == null || selected.isActive());
            deactivateButton.setDisable(selected == null || !selected.isActive());
        }

        private void changeStatus(boolean activate) {
            User selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) {
                return;
            }
            if (!activate && !Dialogs.confirm("Deactivate account", "Deactivate " + selected.getName() + "?",
                    "They will be signed out of new sessions, hidden from drivers/passengers, and unable to use RideMate until reactivated.",
                    "Deactivate", true)) {
                return;
            }
            try {
                adminService.setUserActive(adminId, selected.getUserId(), activate);
                Toast.success(selected.getName() + (activate ? " was activated." : " was deactivated."));
            } catch (RuntimeException e) {
                reportFailure("Could not change the account status", e);
            }
            signature = "";
            refreshAll();
        }

        private void showDetails() {
            User selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) {
                return;
            }
            try {
                User user = adminService.getUserDetails(adminId, selected.getUserId());
                GridPane grid = new GridPane();
                grid.setHgap(18);
                grid.setVgap(9);
                grid.setPadding(new Insets(16, 24, 8, 24));
                int row = 0;
                row = addRow(grid, row, "User ID", user.getUserId());
                row = addRow(grid, row, "Name", user.getName());
                row = addRow(grid, row, "Role", user.getRole());
                row = addRow(grid, row, "Email", user.getEmail());
                row = addRow(grid, row, "Phone", user.getPhone());
                row = addRow(grid, row, "Account status", user.isActive() ? "Active" : "Inactive");
                row = addRow(grid, row, "Verification", user.isVerified() ? "Verified" : "Not verified");
                var created = TimeUtil.parse(user.getCreatedAt());
                row = addRow(grid, row, "Registered", created == null ? "—" : TimeUtil.dateTime(created));
                if (user instanceof Driver driver) {
                    row = addRow(grid, row, "Vehicle type", driver.getVehicleType());
                    row = addRow(grid, row, "Registration", driver.getVehicleRegistration());
                    row = addRow(grid, row, "Availability", driver.isAvailable() ? "Online" : "Offline");
                    addRow(grid, row, "Rating", driver.getRatingText());
                }
                Dialog<ButtonType> dialog = new Dialog<>();
                dialog.setTitle("Account details");
                dialog.setHeaderText(user.getName());
                Dialogs.style(dialog);
                dialog.getDialogPane().setContent(grid);
                dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
                dialog.getDialogPane().lookupButton(ButtonType.CLOSE).getStyleClass().add("button-primary");
                dialog.showAndWait();
            } catch (RuntimeException e) {
                reportFailure("Could not load the account", e);
            }
        }

        private int addRow(GridPane grid, int row, String label, String value) {
            Label caption = new Label(label.toUpperCase(Locale.ROOT));
            caption.getStyleClass().add("field-caption");
            Label text = new Label(value == null ? "—" : value);
            text.setStyle("-fx-font-size: 13px;");
            text.setWrapText(true);
            text.setMaxWidth(340);
            grid.add(caption, 0, row);
            grid.add(text, 1, row);
            return row + 1;
        }

        private void showEditDialog() {
            User selected = table.getSelectionModel().getSelectedItem();
            if (selected == null) {
                return;
            }
            Dialog<ButtonType> dialog = new Dialog<>();
            dialog.setTitle("Edit account");
            dialog.setHeaderText("Edit " + selected.getName());
            Dialogs.style(dialog);

            TextField name = new TextField(selected.getName());
            TextField phone = new TextField(selected.getPhone());
            ComboBox<String> vehicle = new ComboBox<>();
            TextField registration = new TextField();
            vehicle.getItems().addAll(Validation.VEHICLE_TYPES);
            vehicle.setMaxWidth(Double.MAX_VALUE);

            VBox form = new VBox(8);
            form.setPadding(new Insets(14, 22, 4, 22));
            form.setPrefWidth(400);
            form.getChildren().addAll(caption("FULL NAME"), name, caption("PHONE NUMBER"), phone);
            if (selected instanceof Driver driver) {
                vehicle.setValue(driver.getVehicleType());
                registration.setText(driver.getVehicleRegistration());
                form.getChildren().addAll(caption("VEHICLE TYPE"), vehicle, caption("VEHICLE REGISTRATION"), registration);
            }
            Label note = new Label("Email, role, password and verification can't be changed here.");
            note.getStyleClass().add("muted-text");
            Label error = new Label();
            error.getStyleClass().add("error-text");
            error.setWrapText(true);
            form.getChildren().addAll(note, error);
            dialog.getDialogPane().setContent(form);

            ButtonType save = new ButtonType("Save changes", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().addAll(save, new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE));
            Node saveButton = dialog.getDialogPane().lookupButton(save);
            saveButton.getStyleClass().add("button-primary");
            // Validate through the service; on failure keep the dialog open and explain why.
            saveButton.addEventFilter(ActionEvent.ACTION, event -> {
                try {
                    adminService.updateUserInfo(adminId, selected.getUserId(), name.getText(), phone.getText(),
                            vehicle.getValue(), registration.getText());
                } catch (IllegalArgumentException | NotAuthorizedException e) {
                    error.setText(e.getMessage());
                    event.consume();
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Admin edit failed", e);
                    error.setText("Could not save the changes. Please try again.");
                    event.consume();
                }
            });

            if (dialog.showAndWait().filter(b -> b == save).isPresent()) {
                Toast.success("Account updated.");
                signature = "";
                refreshAll();
            }
        }

        private Label caption(String text) {
            Label label = new Label(text);
            label.getStyleClass().add("field-caption");
            return label;
        }
    }

    // ------------------------------------------------------------------
    // Locations
    // ------------------------------------------------------------------

    private void refreshLocations() {
        locationListView.getItems().setAll(locationService.getAllLocations());
    }

    @FXML
    private void addLocation() {
        try {
            String name = locationNameField.getText().trim();
            double distance = Double.parseDouble(distanceField.getText().trim());
            locationService.addLocation(adminId, name, distance);
            refreshLocations();
            locationNameField.clear();
            distanceField.clear();
            locationListView.getSelectionModel().clearSelection();
            Toast.success("Location added.");
            refreshAudit();
        } catch (NumberFormatException e) {
            Toast.error("Enter a valid distance.");
        } catch (RuntimeException e) {
            reportFailure("Could not add the location", e);
        }
    }

    @FXML
    private void updateLocation() {
        Location selected = locationListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            Toast.error("Select a location first.");
            return;
        }
        try {
            locationService.updateLocation(adminId, selected.getLocationId(),
                    locationNameField.getText().trim(), Double.parseDouble(distanceField.getText().trim()));
            refreshLocations();
            Toast.success("Location updated.");
            refreshAudit();
        } catch (NumberFormatException e) {
            Toast.error("Enter a valid distance.");
        } catch (RuntimeException e) {
            reportFailure("Could not update the location", e);
        }
    }

    @FXML
    private void deactivateLocation() {
        Location selected = locationListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            Toast.error("Select a location first.");
            return;
        }
        if (!Dialogs.confirm("Deactivate location", "Deactivate " + selected.getLocationName() + "?",
                "Passengers will no longer be able to choose it as a pickup or destination.", "Deactivate", true)) {
            return;
        }
        try {
            locationService.deactivateLocation(adminId, selected.getLocationId());
            refreshLocations();
            Toast.success("Location deactivated.");
            refreshAudit();
        } catch (RuntimeException e) {
            reportFailure("Could not deactivate the location", e);
        }
    }

    @FXML
    private void activateLocation() {
        Location selected = locationListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            Toast.error("Select a location first.");
            return;
        }
        try {
            locationService.activateLocation(adminId, selected.getLocationId());
            refreshLocations();
            Toast.success("Location activated.");
            refreshAudit();
        } catch (RuntimeException e) {
            reportFailure("Could not activate the location", e);
        }
    }

    // ------------------------------------------------------------------
    // Fare rules
    // ------------------------------------------------------------------

    private void loadFareRule() {
        String vehicle = vehicleBox.getValue();
        if (vehicle == null) {
            return;
        }
        FareRule rule = fareService.getFareRule(vehicle);
        if (rule != null) {
            baseFareField.setText(String.valueOf(rule.getBaseFare()));
            perKmField.setText(String.valueOf(rule.getPerKmRate()));
            minimumFareField.setText(String.valueOf(rule.getMinimumFare()));
            multiplierField.setText(String.valueOf(rule.getMultiplier()));
        }
    }

    @FXML
    private void saveFareRule() {
        try {
            fareService.updateFareRule(adminId, vehicleBox.getValue(),
                    Double.parseDouble(baseFareField.getText()),
                    Double.parseDouble(perKmField.getText()),
                    Double.parseDouble(minimumFareField.getText()),
                    Double.parseDouble(multiplierField.getText()));
            Toast.success("Fare rule saved.");
            refreshAudit();
        } catch (NumberFormatException e) {
            Toast.error("Enter valid numeric fare values.");
        } catch (RuntimeException e) {
            reportFailure("Could not save the fare rule", e);
        }
    }

    // ------------------------------------------------------------------

    @FXML
    private void logout() {
        if (refreshTimeline != null) {
            refreshTimeline.stop();
        }
        SessionManager.logout();
        try {
            App.showView("login");
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not open the login screen", e);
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
