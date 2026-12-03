package ridemate;

import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.animation.KeyFrame;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import ridemate.database.DatabaseConnection;
import ridemate.models.Driver;
import ridemate.models.Ride;
import ridemate.services.*;
import ridemate.utils.OtpInput;

import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * End-to-end UI test: launches the real application window and drives the real screens.
 * Needs a display (e.g. xvfb-run) and -Dridemate.db=<throw-away file>. Screenshots go to -Dshots=<dir>.
 */
public class UiFlowTest extends Application {

    static int passed = 0, failed = 0;
    static final List<String> failures = new ArrayList<>();
    static Stage mainStage;
    static final String SHOTS = System.getProperty("shots", "/tmp/shots");
    static volatile Consumer<DialogPane> dialogScript;
    static final Set<Window> handled = Collections.newSetFromMap(new IdentityHashMap<>());

    public static void main(String[] args) throws Exception {
        new File(SHOTS).mkdirs();
        java.nio.file.Files.deleteIfExists(java.nio.file.Path.of(System.getProperty("ridemate.db")));
        launch(args);
    }

    @Override
    public void start(Stage stage) throws Exception {
        mainStage = stage;
        new App().start(stage);
        Timeline watcher = new Timeline(new KeyFrame(Duration.millis(120), e -> watchDialogs()));
        watcher.setCycleCount(Timeline.INDEFINITE);
        watcher.play();
        Thread t = new Thread(() -> {
            try { scenario(); }
            catch (Throwable ex) { ex.printStackTrace(); check("scenario aborted: " + ex, false); }
            System.out.println("\nUI RESULT: " + passed + " passed, " + failed + " failed");
            failures.forEach(f -> System.out.println("  FAILED: " + f));
            System.out.flush();
            System.exit(failed == 0 ? 0 : 1);
        }, "scenario");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------ dialog watcher
    static void watchDialogs() {
        for (Window w : new ArrayList<>(Window.getWindows())) {
            if (w != mainStage && w.isShowing() && w.getScene() != null && w.getScene().getRoot() instanceof DialogPane dp
                    && !handled.contains(w) && dialogScript != null) {
                handled.add(w);
                Consumer<DialogPane> script = dialogScript;
                dialogScript = null;
                PauseTransition wait = new PauseTransition(Duration.millis(450));
                wait.setOnFinished(e -> script.accept(dp));
                wait.play();
            }
        }
    }

    static void pressDialog(DialogPane dp, ButtonBar.ButtonData data) {
        for (ButtonType bt : dp.getButtonTypes())
            if (bt.getButtonData() == data) { ((Button) dp.lookupButton(bt)).fire(); return; }
    }

    // ------------------------------------------------------------ helpers
    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  ok   " + name); }
        else { failed++; failures.add(name); System.out.println("  FAIL " + name); }
    }

    static <T> T fx(Callable<T> c) throws Exception {
        FutureTask<T> task = new FutureTask<>(c);
        Platform.runLater(task);
        return task.get(40, TimeUnit.SECONDS);
    }
    static void fxRun(Runnable r) throws Exception { fx(() -> { r.run(); return null; }); }
    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    static Node view() throws Exception { return fx(App::currentView); }
    @SuppressWarnings("unchecked")
    static <T extends Node> T find(String id) throws Exception { return fx(() -> (T) App.currentView().lookup("#" + id)); }
    static boolean exists(String id) throws Exception { return fx(() -> App.currentView() != null && App.currentView().lookup("#" + id) != null); }

    static boolean waitFor(Callable<Boolean> cond, long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try { if (cond.call()) return true; } catch (Exception ignored) { }
            sleep(120);
        }
        return false;
    }
    static boolean waitView(String id) throws Exception { return waitFor(() -> exists(id), 10000); }

    static void type(String id, String text) throws Exception { fxRun(() -> ((TextInputControl) App.currentView().lookup("#" + id)).setText(text)); }
    static String text(String id) throws Exception { return fx(() -> { Node n = App.currentView().lookup("#" + id); return n instanceof Labeled l ? l.getText() : ((TextInputControl) n).getText(); }); }
    static void click(String id) throws Exception { fxRun(() -> ((ButtonBase) App.currentView().lookup("#" + id)).fire()); }
    /** A node counts only if it and every ancestor are visible (hidden tabs keep their nodes in the scene). */
    static boolean showing(Node n) {
        for (Node p = n; p != null; p = p.getParent()) if (!p.isVisible()) return false;
        return n.getScene() != null;
    }
    static void clickText(String label) throws Exception {
        fxRun(() -> {
            for (Node n : App.currentView().lookupAll(".button"))
                if (n instanceof Button b && label.equals(b.getText()) && !b.isDisabled() && showing(b)) { b.fire(); return; }
            throw new IllegalStateException("No enabled button with text '" + label + "'");
        });
    }
    static boolean buttonEnabled(String label) throws Exception {
        return fx(() -> { for (Node n : App.currentView().lookupAll(".button")) if (n instanceof Button b && label.equals(b.getText()) && showing(b)) return !b.isDisabled(); return false; });
    }
    static boolean visible(String id) throws Exception { return fx(() -> { Node n = App.currentView().lookup("#" + id); return n != null && n.isVisible() && n.isManaged(); }); }

    static void shot(String name) throws Exception {
        sleep(700);
        new ProcessBuilder("scrot", "-o", SHOTS + "/" + name + ".png").inheritIO().start().waitFor();
    }

    static String sql(String q, Object... p) {
        try (Connection c = DatabaseConnection.getConnection(); PreparedStatement ps = c.prepareStatement(q)) {
            for (int i = 0; i < p.length; i++) ps.setObject(i + 1, p[i]);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    static void login(String email, String password, boolean driver) throws Exception {
        waitView("loginButton");
        fxRun(() -> { ToggleButton t = (ToggleButton) App.currentView().lookup(driver ? "#driverToggle" : "#passengerToggle"); t.setSelected(true); t.fire(); });
        type("emailField", email);
        type("passwordField", password);
        click("loginButton");
    }

    static void logoutViaButton() throws Exception {
        clickText("Logout");
        check("logout returns to sign-in screen", waitView("loginButton"));
    }

    static void selectListItem(String id, int index) throws Exception {
        fxRun(() -> ((ListView<?>) App.currentView().lookup("#" + id)).getSelectionModel().select(index));
    }
    static int listSize(String id) throws Exception { return fx(() -> ((ListView<?>) App.currentView().lookup("#" + id)).getItems().size()); }

    // ------------------------------------------------------------ scenario
    static void scenario() throws Exception {
        VerificationService otp = VerificationService.getInstance();

        // ---------- sign-in screen
        System.out.println("\n== Sign-in / registration / OTP");
        check("sign-in screen shown first", waitView("loginButton"));
        shot("01_login");

        fxRun(() -> { try { App.showView("register"); } catch (Exception e) { throw new RuntimeException(e); } });
        check("register screen opens", waitView("registerButton"));
        fxRun(() -> { ToggleButton t = (ToggleButton) App.currentView().lookup("#driverToggle"); t.setSelected(true); t.fire(); });
        check("driver-only fields appear for the Driver role", visible("driverFields"));
        type("nameField", "Dina Driver"); type("emailField", "dina@test.com"); type("phoneField", "01711000111");
        type("passwordField", "password1"); type("confirmPasswordField", "password1");
        fxRun(() -> ((ComboBox<String>) App.currentView().lookup("#vehicleTypeBox")).setValue("Car"));
        type("vehicleRegistrationField", "DHA-1234");
        shot("02_register_driver");

        // mismatched password
        type("confirmPasswordField", "different1"); click("registerButton");
        check("password mismatch blocked with a message", text("statusLabel").contains("do not match"));
        type("confirmPasswordField", "password1"); click("registerButton");
        check("registration proceeds to the OTP screen", waitView("otpHolder"));

        check("DEMO banner is visible on OTP screen", visible("demoBox"));
        String shown = text("demoCode").replace(" ", "");
        check("demo OTP shown as six digits", shown.matches("\\d{6}"));
        check("account created unverified in DB", "0".equals(sql("SELECT is_verified FROM users WHERE email='dina@test.com'")));
        check("resend is on cooldown right after issuing", fx(() -> ((Button) App.currentView().lookup("#resendButton")).isDisabled()));
        check("countdown shows time to expiry", text("countdownLabel").startsWith("Code expires in 0"));
        shot("03_verify_demo_otp");

        String wrong = shown.equals("000000") ? "111111" : "000000";
        fxRun(() -> ((OtpInput) ((Pane) App.currentView().lookup("#otpHolder")).getChildren().get(0)).setCode(wrong));
        click("verifyButton");
        check("wrong code shows error + attempts left", text("statusLabel").contains("Incorrect") && text("attemptsLabel").contains("4"));
        check("wrong code does not verify the account", "0".equals(sql("SELECT is_verified FROM users WHERE email='dina@test.com'")));
        shot("04_verify_wrong_code");

        fxRun(() -> ((OtpInput) ((Pane) App.currentView().lookup("#otpHolder")).getChildren().get(0)).setCode("12"));
        click("verifyButton");
        check("incomplete code gives a format message", text("statusLabel").contains("6 digits"));

        fxRun(() -> ((OtpInput) ((Pane) App.currentView().lookup("#otpHolder")).getChildren().get(0)).setCode(shown));
        click("verifyButton");
        check("correct code returns to sign-in with success message", waitView("loginButton") && text("statusLabel").contains("verified"));
        check("account verified in DB", "1".equals(sql("SELECT is_verified FROM users WHERE email='dina@test.com'")));
        check("email pre-filled on sign-in", text("emailField").equals("dina@test.com"));

        // legacy-style (unverified) account signs in -> OTP screen
        AuthService.getInstance().registerPassenger(UUID.randomUUID().toString(), "Lena Legacy", "legacy@test.com", "01712340000", "password1");
        login("legacy@test.com", "password1", false);
        check("unverified account is routed to OTP screen at sign-in (not into the app)", waitView("otpHolder"));
        shot("05_verify_from_login");
        check("session was not started for the unverified account", !SessionManager.isLoggedIn());
        fxRun(() -> { try { App.showView("login"); } catch (Exception e) { throw new RuntimeException(e); } });

        // ---------- invalid login messages
        login("dina@test.com", "wrongpass", true);
        check("wrong password shows an error", waitFor(() -> text("statusLabel").contains("Invalid"), 5000));
        login("dina@test.com", "password1", false);
        check("right password but wrong role is rejected", waitFor(() -> text("statusLabel").contains("Invalid"), 5000));

        // ---------- driver dashboard
        System.out.println("\n== Driver dashboard");
        login("dina@test.com", "password1", true);
        check("driver dashboard opens", waitView("availabilityButton"));
        sleep(500);
        check("fresh driver: completed rides is a real 0", text("completedRidesLabel").equals("0"));
        check("fresh driver: rating says 'Not rated yet' (not 5.0)", text("ratingLabel").equals("Not rated yet"));
        check("fresh driver: earnings are ৳0.00", text("earningsLabel").equals("৳0.00"));
        shot("06_driver_dashboard_offline");
        click("availabilityButton");
        check("driver goes online", waitFor(() -> text("availabilityLabel").contains("Online"), 5000));
        check("availability persisted in DB", "1".equals(sql("SELECT is_available FROM users WHERE email='dina@test.com'")));
        logoutViaButton();

        // ---------- passenger: direct booking
        System.out.println("\n== Passenger: direct booking");
        AuthService.getInstance().registerPassenger(UUID.randomUUID().toString(), "Paul Passenger", "paul@test.com", "01722220000", "password1");
        otp.verify("paul@test.com", otp.issueCode("paul@test.com").code());
        login("paul@test.com", "password1", false);
        check("passenger dashboard opens", waitView("requestButton"));
        sleep(500);
        check("new passenger: all four statistics are real zeros", text("totalRidesLabel").equals("0") && text("completedRidesLabel").equals("0")
                && text("activeRidesLabel").equals("0") && text("totalSpentLabel").equals("৳0.00"));
        shot("07_passenger_dashboard_empty");

        fxRun(() -> { ((ComboBox<String>) App.currentView().lookup("#pickupBox")).setValue("Savar");
                      ((ComboBox<String>) App.currentView().lookup("#destinationBox")).setValue("Mirpur");
                      ((ComboBox<String>) App.currentView().lookup("#vehicleBox")).setValue("Motorcycle"); });
        check("no Motorcycle driver online -> empty driver list", waitFor(() -> listSize("driverList") == 0, 5000));
        fxRun(() -> ((ComboBox<String>) App.currentView().lookup("#vehicleBox")).setValue("Car"));
        check("online Car driver appears in discovery list", waitFor(() -> listSize("driverList") == 1, 5000));
        click("bookDriverButton");
        check("Book is disabled until a driver is selected (no ride created)", "0".equals(sql("SELECT COUNT(*) FROM rides")));
        selectListItem("driverList", 0);
        click("fareLabel".isEmpty() ? "requestButton" : "bookDriverButton");
        check("direct booking creates a REQUESTED ride addressed to the driver",
                waitFor(() -> "1".equals(sql("SELECT COUNT(*) FROM rides WHERE status='REQUESTED' AND driver_id=(SELECT user_id FROM users WHERE email='dina@test.com')")), 5000));
        check("ride appears in My rides", waitFor(() -> listSize("rideHistoryList") == 1, 5000));
        selectListItem("rideHistoryList", 0);
        check("Cancel enabled for a REQUESTED ride, Rate/Chat disabled", buttonEnabled("Cancel ride") && !buttonEnabled("Rate driver") && !buttonEnabled("Open chat"));
        shot("08_passenger_direct_booking");

        // double-click protection: same booking again
        fxRun(() -> { ((ListView<?>) App.currentView().lookup("#driverList")).getSelectionModel().select(0); });
        click("bookDriverButton");
        sleep(400);
        check("duplicate booking attempt does not create a 2nd request", "1".equals(sql("SELECT COUNT(*) FROM rides")));
        logoutViaButton();

        // ---------- driver accepts
        System.out.println("\n== Driver accepts direct booking");
        login("dina@test.com", "password1", true);
        check("driver sees the incoming request", waitView("requestList") && waitFor(() -> listSize("requestList") == 1, 6000));
        shot("09_driver_incoming_request");
        selectListItem("requestList", 0);
        click("acceptButton");
        check("accept -> active ride card appears", waitFor(() -> visible("activeRideCard"), 6000));
        check("DB: ride ACCEPTED and driver busy", "ACCEPTED".equals(sql("SELECT status FROM rides")) && "0".equals(sql("SELECT is_available FROM users WHERE email='dina@test.com'")));
        check("Go-offline is blocked during an active ride", fx(() -> ((Button) App.currentView().lookup("#availabilityButton")).isDisabled()));
        shot("10_driver_active_ride");

        // ---------- chat (driver, light)
        System.out.println("\n== Chat");
        clickText("Open chat");
        check("chat opens", waitView("conversationList"));
        check("conversation for the ride is selected automatically", waitFor(() -> fx(() -> ((ListView<?>) App.currentView().lookup("#conversationList")).getSelectionModel().getSelectedItem() != null), 5000));
        check("composer visible while the ride is active", visible("composerBox"));
        check("Send disabled with empty input", fx(() -> ((Button) App.currentView().lookup("#sendButton")).isDisabled()));
        type("messageInput", "Hello Paul, I'm on my way!");
        check("Send enabled once text is entered", !fx(() -> ((Button) App.currentView().lookup("#sendButton")).isDisabled()));
        fxRun(() -> { TextArea ta = (TextArea) App.currentView().lookup("#messageInput");
                      ta.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false)); });
        check("Enter sends the message", waitFor(() -> "1".equals(sql("SELECT COUNT(*) FROM messages")), 4000));
        check("input cleared after sending", text("messageInput").isEmpty());
        type("messageInput", "Line one");
        fxRun(() -> { TextArea ta = (TextArea) App.currentView().lookup("#messageInput");
                      ta.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, true, false, false, false)); });
        check("Shift+Enter adds a newline and does NOT send", text("messageInput").contains("\n") && "1".equals(sql("SELECT COUNT(*) FROM messages")));
        fxRun(() -> ((TextArea) App.currentView().lookup("#messageInput")).clear());
        check("sent message rendered as a bubble", fx(() -> ((VBoxHolder) () -> (Parent) App.currentView().lookup("#messageBox")).children() >= 2));
        shot("11_chat_light_driver");

        click("themeButton");
        check("theme toggle adds the dark class", fx(() -> App.currentView().getStyleClass().contains("dark")));
        check("theme persisted to the user's preference", waitFor(() -> "DARK".equals(sql("SELECT chat_theme FROM users WHERE email='dina@test.com'")), 3000));
        shot("12_chat_dark_driver");
        clickText("← Back to dashboard");
        check("back returns to driver dashboard", waitView("availabilityButton"));
        logoutViaButton();

        // ---------- passenger side of chat
        login("paul@test.com", "password1", false);
        check("passenger dashboard shows unread count on Messages", waitFor(() -> text("messagesButton").contains("(1)"), 6000));
        selectListItem("rideHistoryList", 0);
        check("passenger can open chat for the accepted ride", buttonEnabled("Open chat"));
        clickText("Open chat");
        check("passenger chat opens with message history", waitView("conversationList")
                && waitFor(() -> fx(() -> ((VBoxHolder) () -> (Parent) App.currentView().lookup("#messageBox")).children() >= 2), 5000));
        check("light theme for a user who never changed it", fx(() -> !App.currentView().getStyleClass().contains("dark")));
        check("messages marked read when conversation is open", waitFor(() -> "0".equals(sql("SELECT COUNT(*) FROM messages WHERE read_at IS NULL")), 5000));
        shot("13_chat_light_passenger");
        type("messageInput", "Great, see you soon");
        click("sendButton");
        check("passenger reply stored", waitFor(() -> "2".equals(sql("SELECT COUNT(*) FROM messages")), 4000));
        clickText("← Back to dashboard");
        waitView("requestButton");
        logoutViaButton();

        // ---------- complete ride
        System.out.println("\n== Complete + rate");
        login("dina@test.com", "password1", true);
        waitView("completeButton");
        check("driver sees unread reply badge", waitFor(() -> text("messagesButton").contains("(1)"), 6000));
        dialogScript = dp -> pressDialog(dp, ButtonBar.ButtonData.OK_DONE);
        click("completeButton");
        check("complete asks for confirmation then completes the ride", waitFor(() -> "COMPLETED".equals(sql("SELECT status FROM rides")), 6000));
        check("driver is available again", waitFor(() -> "1".equals(sql("SELECT is_available FROM users WHERE email='dina@test.com'")), 4000));
        check("driver stats update from DB: 1 ride, earnings > 0", waitFor(() -> text("completedRidesLabel").equals("1") && !text("earningsLabel").equals("৳0.00"), 6000));
        check("rating still 'Not rated yet' before any review", text("ratingLabel").equals("Not rated yet"));
        shot("14_driver_after_complete");
        logoutViaButton();

        login("paul@test.com", "password1", false);
        waitView("requestButton");
        check("ride shows COMPLETED in history", waitFor(() -> listSize("rideHistoryList") == 1, 5000));
        selectListItem("rideHistoryList", 0);
        check("Rate enabled for completed unrated ride, Cancel disabled", waitFor(() -> buttonEnabled("Rate driver") && !buttonEnabled("Cancel ride"), 3000));
        dialogScript = dp -> {
            List<Node> stars = new ArrayList<>(dp.lookupAll(".star-button"));
            ((Button) stars.get(3)).fire();                                   // 4 stars
            ((TextArea) dp.lookup(".text-area")).setText("Friendly and on time");
            try { new ProcessBuilder("scrot", "-o", SHOTS + "/15_rating_dialog.png").start().waitFor(); } catch (Exception ignored) { }
            pressDialog(dp, ButtonBar.ButtonData.OK_DONE);
        };
        click("rateButton");
        check("rating stored (4 stars, review text)", waitFor(() -> "4".equals(sql("SELECT stars FROM ratings")) && "Friendly and on time".equals(sql("SELECT review FROM ratings")), 6000));
        check("Rate is now disabled for that ride (one rating per ride)", waitFor(() -> !buttonEnabled("Rate driver"), 5000));
        shot("16_passenger_after_rating");

        // completed chat is read-only
        clickText("Open chat");
        check("completed ride chat opens", waitView("conversationList"));
        check("history still readable", waitFor(() -> fx(() -> ((VBoxHolder) () -> (Parent) App.currentView().lookup("#messageBox")).children() >= 2), 5000));
        check("composer hidden and read-only banner shown", waitFor(() -> !visible("composerBox") && visible("readOnlyBanner"), 4000));
        shot("17_chat_readonly_completed");
        clickText("← Back to dashboard");
        waitView("requestButton");

        // ---------- broadcast request visible on the driver dashboard (any vehicle type)
        System.out.println("\n== Driver sees broadcast requests");
        {
            ridemate.models.Passenger paulP = (ridemate.models.Passenger) UserService.getInstance().findById(sql("SELECT user_id FROM users WHERE email='paul@test.com'"));
            Ride broadcast = RideService.getInstance().createRide(paulP, "Uttara", "Savar", "Motorcycle");   // driver Dina drives a Car
            logoutViaButton();
            login("dina@test.com", "password1", true);
            waitView("availabilityButton");
            ridemate.models.Driver dinaD = (ridemate.models.Driver) UserService.getInstance().findById(sql("SELECT user_id FROM users WHERE email='dina@test.com'"));
            RideService.getInstance().setDriverAvailability(dinaD, false);
            waitFor(() -> text("availabilityLabel").contains("Offline"), 6000);
            check("offline driver is told that a request is waiting and how to see it", waitFor(() -> fx(() -> {
                Label ph = (Label) ((ListView<?>) App.currentView().lookup("#requestList")).getPlaceholder();
                return ph.getText().contains("waiting") && ph.getText().contains("Go online"); }), 8000));
            shot("19b_driver_offline_request_waiting");
            check("driver goes online to receive requests", waitFor(() -> text("availabilityLabel").contains("Online") || fx(() -> { ((Button) App.currentView().lookup("#availabilityButton")).fire(); return false; }), 6000));
            check("broadcast request (different vehicle type) appears in the driver's Incoming requests", waitFor(() -> listSize("requestList") == 1, 8000));
            shot("19a_driver_broadcast_request");
            selectListItem("requestList", 0);
            check("Accept and Reject enabled for the selected request", buttonEnabled("Accept") && buttonEnabled("Reject"));
            RideService.getInstance().cancelRide(broadcast, paulP);
            check("request disappears when the passenger cancels it", waitFor(() -> listSize("requestList") == 0, 8000));
            logoutViaButton();
            login("paul@test.com", "password1", false);
            waitView("requestButton");
        }

        // ---------- profile (passenger)
        System.out.println("\n== Profile");
        clickText("My profile");
        check("profile opens", waitView("saveButton"));
        check("form pre-filled from DB", text("nameField").equals("Paul Passenger") && text("phoneField").equals("01722220000"));
        check("email field is read-only", fx(() -> ((TextField) App.currentView().lookup("#emailField")).isDisabled()));
        check("Save disabled until something changes", fx(() -> ((Button) App.currentView().lookup("#saveButton")).isDisabled()));
        type("phoneField", "12");
        check("Save enabled after an edit", !fx(() -> ((Button) App.currentView().lookup("#saveButton")).isDisabled()));
        click("saveButton");
        check("invalid phone is rejected with a message", text("statusLabel").contains("phone"));
        check("DB unchanged after invalid save", "01722220000".equals(sql("SELECT phone FROM users WHERE email='paul@test.com'")));
        type("nameField", "Paul P. Passenger"); type("phoneField", "+8801722221111");
        shot("18_profile_passenger");
        click("saveButton");
        check("valid edit persisted", waitFor(() -> "Paul P. Passenger".equals(sql("SELECT name FROM users WHERE email='paul@test.com'")), 4000)
                && "+8801722221111".equals(sql("SELECT phone FROM users WHERE email='paul@test.com'")));
        check("header refreshed immediately", text("nameLabel").equals("Paul P. Passenger"));
        check("session user object refreshed", SessionManager.getCurrentUser().getName().equals("Paul P. Passenger"));
        clickText("← Back to dashboard");
        check("dashboard greeting uses the new name", waitView("greetingLabel") && text("greetingLabel").contains("Paul P. Passenger"));
        logoutViaButton();

        // driver profile with review + vehicle
        login("dina@test.com", "password1", true);
        waitView("availabilityButton");
        check("driver dashboard now shows the REAL rating (4.0, 1 rating)", waitFor(() -> text("ratingLabel").startsWith("4.0") && text("ratingCountLabel").startsWith("1 rating"), 6000));
        clickText("My profile");
        check("driver profile opens with vehicle fields", waitView("saveButton") && visible("driverFields") && text("vehicleRegistrationField").equals("DHA-1234"));
        check("driver profile lists the real review", waitFor(() -> fx(() -> ((ListView<?>) App.currentView().lookup("#reviewList")).getItems().size() == 1), 4000));
        type("vehicleRegistrationField", "DHA-9999");
        click("saveButton");
        check("driver vehicle registration persisted", waitFor(() -> "DHA-9999".equals(sql("SELECT vehicle_registration FROM users WHERE email='dina@test.com'")), 4000));
        shot("19_profile_driver");
        clickText("← Back to dashboard");
        waitView("availabilityButton");
        logoutViaButton();

        // ---------- access control
        System.out.println("\n== Access control in navigation");
        login("paul@test.com", "password1", false);
        waitView("requestButton");
        fxRun(() -> { try { App.showView("admin-dashboard"); } catch (Exception e) { throw new RuntimeException(e); } });
        check("passenger forced to sign-in when opening admin dashboard", waitView("loginButton") && !exists("overviewPane"));
        check("...and the session was cleared", !SessionManager.isLoggedIn());
        shot("20_denied_admin_access");
        login("dina@test.com", "password1", true);
        waitView("availabilityButton");
        fxRun(() -> { try { App.showView("passenger-dashboard"); } catch (Exception e) { throw new RuntimeException(e); } });
        check("driver cannot open the passenger dashboard", waitView("loginButton"));

        // ---------- admin
        System.out.println("\n== Admin");
        login("admin@ridemate.com", "Admin@123", false);
        check("admin signs in via the database account", waitView("overviewPane"));
        sleep(800);
        int cards = fx(() -> ((javafx.scene.layout.FlowPane) App.currentView().lookup("#overviewPane")).getChildren().size());
        check("overview shows real statistic cards", cards == 7);
        check("overview numbers come from DB (2 passengers, 1 driver)", fx(() -> { String s = ""; for (Node n : App.currentView().lookupAll(".stat-value")) s += ((Label) n).getText() + ","; return s; })
                .startsWith("2,1,"));
        shot("21_admin_overview");
        TabPane tabs = fx(() -> (TabPane) App.currentView().lookup(".tab-pane"));
        fxRun(() -> tabs.getSelectionModel().select(1));
        sleep(500);
        TableView<?> pt = fx(() -> { for (Node n : App.currentView().lookupAll(".table-view")) if (showing(n)) return (TableView<?>) n; return null; });
        check("passenger table lists the 2 real passengers", waitFor(() -> fx(() -> pt.getItems().size() == 2), 4000));
        shot("22_admin_passengers");
        // search + filter
        fxRun(() -> { for (Node n : App.currentView().lookupAll(".text-field")) if (n instanceof TextField f && f.getPromptText() != null && f.getPromptText().startsWith("Search by name, email, phone or ID")) f.setText("paul"); });
        check("search narrows the table", waitFor(() -> fx(() -> pt.getItems().size() == 1), 4000));
        fxRun(() -> tabs.getSelectionModel().select(2));
        sleep(500);
        TableView<?> dt = fx(() -> { for (Node n : App.currentView().lookupAll(".table-view")) if (showing(n)) return (TableView<?>) n; return null; });
        check("driver table lists the driver with vehicle columns", waitFor(() -> fx(() -> dt.getItems().size() == 1 && dt.getColumns().size() >= 10), 4000));
        shot("23_admin_drivers");
        fxRun(() -> dt.getSelectionModel().select(0));
        check("Deactivate enabled for the selected active driver", waitFor(() -> buttonEnabled("Deactivate") , 3000));
        dialogScript = dp -> { try { new ProcessBuilder("scrot", "-o", SHOTS + "/24_admin_confirm_deactivate.png").start().waitFor(); } catch (Exception ignored) { } pressDialog(dp, ButtonBar.ButtonData.OK_DONE); };
        clickText("Deactivate");
        check("deactivate (after confirmation) persisted", waitFor(() -> "0".equals(sql("SELECT is_active FROM users WHERE email='dina@test.com'")), 6000));
        check("audit log written for the action", "USER_DEACTIVATED".equals(sql("SELECT action FROM admin_audit_log ORDER BY log_id DESC LIMIT 1")));
        fxRun(() -> tabs.getSelectionModel().select(5));
        sleep(600);
        shot("25_admin_audit_log");
        fxRun(() -> tabs.getSelectionModel().select(3));
        sleep(500);
        shot("26_admin_locations");
        logoutViaButton();

        login("dina@test.com", "password1", true);
        check("deactivated driver cannot sign in (clear message)", waitFor(() -> text("statusLabel").contains("deactivated"), 6000));
        shot("27_deactivated_login");
    }

    /** tiny helper so lambdas above stay readable */
    interface VBoxHolder {
        Parent get();
        default int children() { return get() == null ? -1 : get().getChildrenUnmodifiable().size(); }
    }
}
