package ridemate.controllers;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import ridemate.App;
import ridemate.models.ChatMessage;
import ridemate.models.ConversationSummary;
import ridemate.models.User;
import ridemate.services.ChatService;
import ridemate.services.SessionManager;
import ridemate.services.UserService;
import ridemate.utils.AnimatedListCell;
import ridemate.utils.AnimationUtils;
import ridemate.utils.Avatar;
import ridemate.utils.TimeUtil;
import ridemate.utils.Toast;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Two-panel chat: conversation list on the left, active conversation on the right. */
public class ChatController {

    private static final Logger LOG = Logger.getLogger(ChatController.class.getName());

    @FXML private BorderPane root;
    @FXML private Button themeButton;
    @FXML private TextField searchField;
    @FXML private ListView<ConversationSummary> conversationList;
    @FXML private Label listPlaceholder;

    @FXML private VBox conversationPane;
    @FXML private HBox chatHeader;
    @FXML private StackPane headerAvatarHolder;
    @FXML private Label headerName;
    @FXML private Label headerRide;
    @FXML private Label headerStatus;
    @FXML private ScrollPane messageScroll;
    @FXML private VBox messageBox;
    @FXML private HBox readOnlyBanner;
    @FXML private Label readOnlyText;
    @FXML private VBox composerBox;
    @FXML private TextArea messageInput;
    @FXML private Button sendButton;
    @FXML private Label charCounter;
    @FXML private VBox emptyPane;
    @FXML private Label emptyTitle;
    @FXML private Label emptyText;

    private final ChatService chat = ChatService.getInstance();
    private final ObservableList<ConversationSummary> items = FXCollections.observableArrayList();
    private FilteredList<ConversationSummary> filtered;

    private User user;
    private Timeline refresh;
    private ConversationSummary active;
    private String conversationSignature = "";
    private String listSignature = "";
    private boolean restoringSelection;
    private String pendingRideId;

    @FXML
    private void initialize() {
        user = SessionManager.getCurrentUser();
        if (user == null) {
            return;
        }

        applyTheme("DARK".equalsIgnoreCase(user.getChatTheme()));

        filtered = new FilteredList<>(items, c -> true);
        conversationList.setItems(filtered);
        conversationList.setCellFactory(view -> new ConversationCell());
        searchField.textProperty().addListener((obs, oldValue, text) -> {
            String query = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            filtered.setPredicate(c -> query.isEmpty()
                    || c.otherName().toLowerCase(Locale.ROOT).contains(query)
                    || c.route().toLowerCase(Locale.ROOT).contains(query)
                    || (c.lastMessage() != null && c.lastMessage().toLowerCase(Locale.ROOT).contains(query)));
            listPlaceholder.setText(query.isEmpty() ? "No conversations yet" : "No conversations match your search.");
            reselectActive();
        });
        conversationList.getSelectionModel().selectedItemProperty().addListener((obs, oldValue, selected) -> {
            if (!restoringSelection && selected != null) {
                openConversation(selected);
            }
        });

        // Enter sends, Shift+Enter inserts a new line.
        messageInput.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER) {
                event.consume();
                if (event.isShiftDown()) {
                    messageInput.insertText(messageInput.getCaretPosition(), "\n");
                } else {
                    sendMessage();
                }
            }
        });
        messageInput.textProperty().addListener((obs, oldValue, text) -> updateComposerState());

        refreshConversations();
        showEmptyPane();

        refresh = new Timeline(new KeyFrame(Duration.seconds(2), e -> tick()));
        refresh.setCycleCount(Animation.INDEFINITE);
        refresh.play();
    }

    /** Called by the dashboards to open the chat of a particular ride. */
    public void focusRide(String rideId) {
        pendingRideId = rideId;
        selectPendingRide();
    }

    private void selectPendingRide() {
        if (pendingRideId == null) {
            return;
        }
        for (ConversationSummary summary : filtered) {
            if (summary.rideId().equals(pendingRideId)) {
                pendingRideId = null;
                conversationList.getSelectionModel().select(summary);
                return;
            }
        }
    }

    // ------------------------------------------------------------------
    // Polling
    // ------------------------------------------------------------------

    private void tick() {
        try {
            refreshConversations();
            if (active != null) {
                loadMessages(false);
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Chat refresh failed", e);
        }
    }

    private void refreshConversations() {
        List<ConversationSummary> latest = chat.listConversations(user.getUserId());
        String signature = latest.stream().map(ConversationSummary::signature).reduce("", (a, b) -> a + "§" + b);
        if (signature.equals(listSignature)) {
            return;                                       // nothing changed: no redraw, no flicker
        }
        listSignature = signature;

        String activeId = active == null ? null : active.conversationId();
        restoringSelection = true;
        try {
            items.setAll(latest);
        } finally {
            restoringSelection = false;
        }
        if (activeId != null) {
            for (ConversationSummary summary : latest) {
                if (summary.conversationId().equals(activeId)) {
                    active = summary;
                }
            }
            reselectActive();
        }
        selectPendingRide();
    }

    private void reselectActive() {
        if (active == null) {
            return;
        }
        restoringSelection = true;
        try {
            for (ConversationSummary summary : filtered) {
                if (summary.conversationId().equals(active.conversationId())) {
                    conversationList.getSelectionModel().select(summary);
                    return;
                }
            }
            conversationList.getSelectionModel().clearSelection();
        } finally {
            restoringSelection = false;
        }
    }

    // ------------------------------------------------------------------
    // Active conversation
    // ------------------------------------------------------------------

    private void openConversation(ConversationSummary summary) {
        boolean changed = active == null || !active.conversationId().equals(summary.conversationId());
        active = summary;
        if (changed) {
            conversationSignature = "";
            messageInput.clear();
        }

        headerAvatarHolder.getChildren().setAll(Avatar.create(summary.initials(), summary.otherUserId(), 42));
        headerName.setText(summary.otherName());
        headerRide.setText("Ride " + summary.rideId().substring(Math.min(5, summary.rideId().length()))
                + "  ·  " + summary.route());
        styleStatus(headerStatus, summary.rideStatus());

        emptyPane.setVisible(false);
        emptyPane.setManaged(false);
        conversationPane.setVisible(true);
        conversationPane.setManaged(true);
        if (changed) {
            AnimationUtils.fadeIn(conversationPane, 180);
        }

        loadMessages(true);
        if (changed) {
            Platform.runLater(() -> messageInput.requestFocus());
        }
    }

    private void showEmptyPane() {
        boolean noConversations = items.isEmpty();
        emptyTitle.setText(noConversations ? "No conversations yet" : "Select a conversation");
        emptyText.setText(noConversations
                ? "A chat opens automatically once a driver accepts a ride. You'll find it here, and it stays readable after the ride ends."
                : "Choose a conversation on the left to read and send messages.");
        conversationPane.setVisible(false);
        conversationPane.setManaged(false);
        emptyPane.setVisible(true);
        emptyPane.setManaged(true);
    }

    private void loadMessages(boolean force) {
        if (active == null) {
            return;
        }
        final String conversationId = active.conversationId();
        List<ChatMessage> messages;
        try {
            messages = chat.getMessages(conversationId, user.getUserId());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not load messages", e);
            Toast.error(e.getMessage());
            return;
        }

        // Mark the other person's messages as read while this conversation is open.
        int newlyRead = chat.markRead(conversationId, user.getUserId());
        if (newlyRead > 0) {
            listSignature = "";                          // unread badge changed: redraw the sidebar right away
            Platform.runLater(this::refreshConversations);
        }

        StringBuilder signature = new StringBuilder().append(messages.size());
        for (ChatMessage m : messages) {
            signature.append('|').append(m.messageId()).append(m.isRead() ? 'r' : 'u');
        }
        updateComposerState();
        if (!force && signature.toString().equals(conversationSignature)) {
            return;
        }
        conversationSignature = signature.toString();

        boolean wasAtBottom = messageScroll.getVvalue() >= 0.97 || force;
        renderMessages(messages);
        if (wasAtBottom) {
            Platform.runLater(() -> {
                messageScroll.layout();
                messageScroll.setVvalue(1.0);
            });
        }
    }

    private void renderMessages(List<ChatMessage> messages) {
        messageBox.getChildren().clear();

        if (messages.isEmpty()) {
            Label none = new Label(chat.canSend(active.conversationId(), user.getUserId())
                    ? "No messages yet.\nSay hello to start the conversation."
                    : "There are no messages in this conversation.");
            none.getStyleClass().add("chat-no-messages");
            none.setMaxWidth(Double.MAX_VALUE);
            none.setAlignment(Pos.CENTER);
            none.setPadding(new javafx.geometry.Insets(60, 0, 0, 0));
            messageBox.getChildren().add(none);
            return;
        }

        LocalDate lastDay = null;
        for (ChatMessage message : messages) {
            LocalDate day = message.sentAt() == null ? null : message.sentAt().toLocalDate();
            if (day != null && !day.equals(lastDay)) {
                Label chip = new Label(TimeUtil.dayHeading(day));
                chip.getStyleClass().add("day-chip");
                HBox holder = new HBox(chip);
                holder.setAlignment(Pos.CENTER);
                holder.setPadding(new javafx.geometry.Insets(8, 0, 6, 0));
                messageBox.getChildren().add(holder);
                lastDay = day;
            }
            messageBox.getChildren().add(bubble(message, message.senderId().equals(user.getUserId())));
        }
    }

    private Node bubble(ChatMessage message, boolean mine) {
        Label body = new Label(message.body());
        body.setWrapText(true);
        body.setMaxWidth(460);
        body.getStyleClass().add(mine ? "bubble-text-out" : "bubble-text-in");

        String meta = TimeUtil.time(message.sentAt());
        if (mine) {
            meta += message.isRead() ? "   ✓✓ Read" : "   ✓ Sent";
        }
        Label metaLabel = new Label(meta);
        metaLabel.getStyleClass().add(mine ? "bubble-meta-out" : "bubble-meta-in");
        metaLabel.setMaxWidth(Double.MAX_VALUE);
        metaLabel.setAlignment(Pos.CENTER_RIGHT);

        VBox bubble = new VBox(3, body, metaLabel);
        bubble.getStyleClass().add(mine ? "bubble-out" : "bubble-in");
        bubble.setMaxWidth(Region.USE_PREF_SIZE);

        HBox row = new HBox(bubble);
        row.setAlignment(mine ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
        return row;
    }

    private void updateComposerState() {
        if (active == null) {
            return;
        }
        boolean writable = chat.canSend(active.conversationId(), user.getUserId());
        composerBox.setVisible(writable);
        composerBox.setManaged(writable);
        readOnlyBanner.setVisible(!writable);
        readOnlyBanner.setManaged(!writable);
        if (!writable) {
            readOnlyText.setText(switch (active.rideStatus()) {
                case "COMPLETED" -> "This ride is completed — the conversation is now read-only.";
                case "CANCELLED" -> "This ride was cancelled — the conversation is now read-only.";
                default -> "Messaging is not available for this ride.";
            });
        }

        int length = messageInput.getText() == null ? 0 : messageInput.getText().length();
        charCounter.setText(length + " / " + ChatService.MAX_MESSAGE_LENGTH);
        charCounter.getStyleClass().removeAll("chat-counter", "chat-counter-over");
        charCounter.getStyleClass().add(length > ChatService.MAX_MESSAGE_LENGTH ? "chat-counter-over" : "chat-counter");
        String text = messageInput.getText() == null ? "" : messageInput.getText().strip();
        sendButton.setDisable(text.isEmpty() || length > ChatService.MAX_MESSAGE_LENGTH);
    }

    @FXML
    private void sendMessage() {
        if (active == null) {
            return;
        }
        String text = messageInput.getText();
        if (text == null || text.isBlank()) {
            return;                                       // Enter on an empty box does nothing
        }
        try {
            chat.sendMessage(active.conversationId(), user.getUserId(), text);
            messageInput.clear();
            loadMessages(true);
            listSignature = "";
            refreshConversations();
        } catch (RuntimeException e) {
            Toast.error(e.getMessage());
            loadMessages(true);                           // e.g. the ride just ended: show the read-only state
        }
    }

    // ------------------------------------------------------------------
    // Theme
    // ------------------------------------------------------------------

    @FXML
    private void toggleTheme() {
        boolean dark = !root.getStyleClass().contains("dark");
        applyTheme(dark);
        String theme = dark ? "DARK" : "LIGHT";
        try {
            UserService.getInstance().setChatTheme(user.getUserId(), theme);
            user.setChatTheme(theme);
        } catch (RuntimeException e) {
            Toast.error("Theme changed for this session, but could not be saved.");
        }
    }

    private void applyTheme(boolean dark) {
        root.getStyleClass().remove("dark");
        if (dark) {
            root.getStyleClass().add("dark");
        }
        themeButton.setText(dark ? "Light mode" : "Dark mode");
    }

    // ------------------------------------------------------------------

    @FXML
    private void goBack() {
        if (refresh != null) {
            refresh.stop();
        }
        try {
            App.showHome(SessionManager.getCurrentUser());
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not return to the dashboard", e);
            Toast.error("Could not return to the dashboard.");
        }
    }

    private static void styleStatus(Label label, String status) {
        label.getStyleClass().removeIf(c -> c.startsWith("conv-status") || c.equals("badge") || c.startsWith("badge-"));
        label.setText("ACCEPTED".equals(status) ? "ACTIVE RIDE" : status);
        label.getStyleClass().addAll("conv-status", "ACCEPTED".equals(status) ? "conv-status-live" : "conv-status-done");
    }

    /** One row of the sidebar. */
    private static final class ConversationCell extends AnimatedListCell<ConversationSummary> {

        @Override
        protected String key(ConversationSummary c) {
            return c.signature();
        }

        @Override
        protected Node build(ConversationSummary c) {
            boolean unread = c.unreadCount() > 0;

            Label name = new Label(c.otherName());
            name.getStyleClass().add("conv-name");
            Label time = new Label(TimeUtil.relative(c.lastMessageAt()));
            time.getStyleClass().add(unread ? "conv-time-unread" : "conv-time");
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            HBox top = new HBox(6, name, spacer, time);
            top.setAlignment(Pos.CENTER_LEFT);

            String previewText = c.lastMessage() == null ? "No messages yet"
                    : c.lastMessage().replace('\n', ' ');
            Label preview = new Label(previewText);
            preview.getStyleClass().add(unread ? "conv-preview-unread" : "conv-preview");
            preview.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(preview, Priority.ALWAYS);
            HBox middle = new HBox(8, preview);
            middle.setAlignment(Pos.CENTER_LEFT);
            if (unread) {
                Label badge = new Label(String.valueOf(c.unreadCount()));
                badge.getStyleClass().add("conv-unread");
                middle.getChildren().add(badge);
            }

            Label status = new Label("ACCEPTED".equals(c.rideStatus()) ? "ACTIVE" : c.rideStatus());
            status.getStyleClass().addAll("conv-status", "ACCEPTED".equals(c.rideStatus()) ? "conv-status-live" : "conv-status-done");
            Label route = new Label(c.route());
            route.getStyleClass().add("conv-ride");
            HBox bottom = new HBox(8, status, route);
            bottom.setAlignment(Pos.CENTER_LEFT);

            VBox text = new VBox(3, top, middle, bottom);
            HBox.setHgrow(text, Priority.ALWAYS);
            HBox row = new HBox(12, Avatar.create(c.initials(), c.otherUserId(), 44), text);
            row.setAlignment(Pos.CENTER_LEFT);
            return row;
        }
    }
}
