package ridemate;

import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import ridemate.database.DatabaseInitializer;
import ridemate.models.User;
import ridemate.services.NotAuthorizedException;
import ridemate.services.SessionManager;
import ridemate.utils.AnimationUtils;
import ridemate.utils.Toast;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

public class App extends Application {

    private static Scene scene;
    /** Holds the current screen (index 0) and the toast overlay (index 1). */
    private static StackPane shell;

    @Override
    public void start(Stage stage) throws IOException, SQLException {

        DatabaseInitializer.initialize();

        VBox toastLayer = new VBox(8);
        toastLayer.setAlignment(Pos.TOP_CENTER);
        toastLayer.setPadding(new Insets(84, 18, 18, 18));   // sits below the top bar, never over its buttons
        toastLayer.setPickOnBounds(false);          // only the toasts themselves receive clicks
        Toast.install(toastLayer);

        shell = new StackPane(new StackPane(), toastLayer);
        scene = new Scene(shell, 1100, 720);
        scene.getStylesheets().add(Objects.requireNonNull(
                App.class.getResource("/ridemate/styles/theme.css")).toExternalForm());

        stage.setTitle("RideMate - Ride Sharing System");
        stage.setMinWidth(900);
        stage.setMinHeight(620);
        stage.setScene(scene);
        showView("login");
        stage.show();
    }

    public static Window getWindow() {
        return scene == null ? null : scene.getWindow();
    }

    /** Navigate between application screens. */
    public static void showView(String viewName) throws IOException {
        showView(viewName, null);
    }

    /**
     * Navigate and hand the new screen's controller to {@code init} before it is displayed.
     *
     * <p>Access is checked here, against the database, for every navigation: a signed-in user who is
     * not allowed to see the requested screen (wrong role, deactivated, not verified) is sent back to
     * the login screen instead.</p>
     */
    @SuppressWarnings("unchecked")
    public static <T> void showView(String viewName, Consumer<T> init) throws IOException {
        try {
            requireAccess(viewName);
        } catch (NotAuthorizedException denied) {
            SessionManager.logout();
            Toast.clear();
            display(load("login", null));
            Toast.error(denied.getMessage());
            return;
        }
        if ("login".equals(viewName)) {
            Toast.clear();                                // nothing from the previous session should linger
        }
        display(load(viewName, (Consumer<Object>) init));
    }

    /** Opens the signed-in user's own dashboard. */
    public static void showHome(User user) throws IOException {
        if (user == null) {
            showView("login");
            return;
        }
        showView(switch (user.getRoleCode()) {
            case "PASSENGER" -> "passenger-dashboard";
            case "DRIVER" -> "driver-dashboard";
            default -> "admin-dashboard";
        });
    }

    private static Parent load(String viewName, Consumer<Object> init) throws IOException {
        FXMLLoader loader = new FXMLLoader(App.class.getResource("/ridemate/views/" + viewName + ".fxml"));
        Parent root = loader.load();
        if (init != null) {
            init.accept(loader.getController());
        }
        return root;
    }

    private static void display(Parent root) {
        shell.getChildren().set(0, root);
        AnimationUtils.playScreenEntrance(root);
    }

    /** Which roles may open which screen. Unknown screens are denied. */
    private static void requireAccess(String viewName) {
        switch (viewName) {
            case "login", "register", "verify" -> {
                return;
            }
            default -> {
            }
        }

        Set<String> allowedRoles = switch (viewName) {
            case "admin-dashboard" -> Set.of("ADMIN");
            case "passenger-dashboard" -> Set.of("PASSENGER");
            case "driver-dashboard" -> Set.of("DRIVER");
            case "profile", "chat" -> Set.of("PASSENGER", "DRIVER");
            default -> throw new NotAuthorizedException("That page does not exist.");
        };

        if (!SessionManager.isLoggedIn()) {
            throw new NotAuthorizedException("Please sign in to continue.");
        }
        User fresh = SessionManager.refresh();           // re-read the account from the database
        if (fresh == null) {
            throw new NotAuthorizedException("Your account could not be found.");
        }
        if (!fresh.isActive()) {
            throw new NotAuthorizedException("Your account has been deactivated. Please contact an administrator.");
        }
        if (!allowedRoles.contains(fresh.getRoleCode())) {
            throw new NotAuthorizedException("You do not have access to that page.");
        }
        if (!fresh.isVerified() && !"ADMIN".equals(fresh.getRoleCode())) {
            throw new NotAuthorizedException("Please verify your account first.");
        }
    }

    /** Used by UI tests and screenshots. */
    public static Node currentView() {
        return shell == null ? null : shell.getChildren().get(0);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
