package ridemate.services;

import ridemate.database.DatabaseConnection;
import ridemate.database.Transactions;
import ridemate.models.ChatMessage;
import ridemate.models.ConversationSummary;
import ridemate.utils.TimeUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persistent one-to-one chat, one conversation per ride between its passenger and assigned driver.
 *
 * <p>Every method takes the acting user's id and verifies in SQL that the user is a participant of
 * the conversation, so changing a conversation or ride id can never reveal someone else's messages.
 * Messages can only be sent while the ride is ACCEPTED; afterwards the history stays readable but
 * read-only.</p>
 */
public final class ChatService {

    public static final int MAX_MESSAGE_LENGTH = 1000;

    private static final ChatService INSTANCE = new ChatService();

    private ChatService() {
    }

    public static ChatService getInstance() {
        return INSTANCE;
    }

    // ------------------------------------------------------------------
    // Conversation creation (called when a driver accepts a ride)
    // ------------------------------------------------------------------

    /** Creates the ride's conversation inside the caller's transaction; a ride never gets two. */
    void ensureConversation(Connection connection, String rideId) throws SQLException {
        String sql = """
            INSERT OR IGNORE INTO conversations (conversation_id, ride_id, passenger_id, driver_id, created_at)
            SELECT ?, ride_id, passenger_id, driver_id, ? FROM rides
            WHERE ride_id = ? AND driver_id IS NOT NULL AND status IN ('ACCEPTED', 'COMPLETED')
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, UUID.randomUUID().toString());
            ps.setString(2, LocalDateTime.now().toString());
            ps.setString(3, rideId);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /** The sidebar: only conversations the user takes part in, newest activity first. */
    public List<ConversationSummary> listConversations(String userId) {
        String sql = """
            SELECT c.conversation_id, c.ride_id, r.status AS ride_status,
                   pl.location_name AS pickup, dl.location_name AS destination,
                   o.user_id AS other_id, o.name AS other_name,
                   (SELECT m.message_text FROM messages m WHERE m.conversation_id = c.conversation_id
                    ORDER BY m.sent_at DESC, m.rowid DESC LIMIT 1) AS last_text,
                   (SELECT m.sent_at FROM messages m WHERE m.conversation_id = c.conversation_id
                    ORDER BY m.sent_at DESC, m.rowid DESC LIMIT 1) AS last_at,
                   (SELECT COUNT(*) FROM messages m WHERE m.conversation_id = c.conversation_id
                    AND m.sender_id <> ? AND m.read_at IS NULL) AS unread,
                   c.created_at AS created_at
            FROM conversations c
            JOIN rides r ON r.ride_id = c.ride_id
            JOIN locations pl ON pl.location_id = r.pickup_location_id
            JOIN locations dl ON dl.location_id = r.destination_location_id
            JOIN users o ON o.user_id = CASE WHEN c.passenger_id = ? THEN c.driver_id ELSE c.passenger_id END
            WHERE c.passenger_id = ? OR c.driver_id = ?
            ORDER BY replace(COALESCE(last_at, c.created_at), ' ', 'T') DESC
        """;
        List<ConversationSummary> list = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 1; i <= 4; i++) {
                ps.setString(i, userId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new ConversationSummary(
                            rs.getString("conversation_id"), rs.getString("ride_id"), rs.getString("ride_status"),
                            rs.getString("pickup") + " → " + rs.getString("destination"),
                            rs.getString("other_id"), rs.getString("other_name"),
                            rs.getString("last_text"), TimeUtil.parse(rs.getString("last_at")),
                            rs.getInt("unread")));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load conversations.", e);
        }
    }

    /** Conversation id of a ride, if the user is a participant of it (used to deep-link from a ride). */
    public String findConversationForRide(String rideId, String userId) {
        String sql = "SELECT conversation_id FROM conversations WHERE ride_id = ? AND (passenger_id = ? OR driver_id = ?)";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, rideId);
            ps.setString(2, userId);
            ps.setString(3, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not open the conversation.", e);
        }
    }

    /** Full history of one conversation. Throws if the user is not a participant. */
    public List<ChatMessage> getMessages(String conversationId, String userId) {
        String sql = """
            SELECT m.message_id, m.conversation_id, m.sender_id, u.name AS sender_name,
                   m.message_text, m.sent_at, m.read_at
            FROM messages m
            JOIN conversations c ON c.conversation_id = m.conversation_id
            JOIN users u ON u.user_id = m.sender_id
            WHERE m.conversation_id = ? AND (c.passenger_id = ? OR c.driver_id = ?)
            ORDER BY m.sent_at, m.rowid
        """;
        try (Connection connection = DatabaseConnection.getConnection()) {
            requireParticipant(connection, conversationId, userId);
            List<ChatMessage> list = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, conversationId);
                ps.setString(2, userId);
                ps.setString(3, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new ChatMessage(rs.getString("message_id"), rs.getString("conversation_id"),
                                rs.getString("sender_id"), rs.getString("sender_name"),
                                rs.getString("message_text"), TimeUtil.parse(rs.getString("sent_at")),
                                TimeUtil.parse(rs.getString("read_at"))));
                    }
                }
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load messages.", e);
        }
    }

    /** Marks messages sent by the other person as read. Returns how many changed. */
    public int markRead(String conversationId, String userId) {
        String sql = """
            UPDATE messages SET read_at = ?
            WHERE conversation_id = ? AND sender_id <> ? AND read_at IS NULL
              AND EXISTS (SELECT 1 FROM conversations c WHERE c.conversation_id = messages.conversation_id
                          AND (c.passenger_id = ? OR c.driver_id = ?))
        """;
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, LocalDateTime.now().toString());
            ps.setString(2, conversationId);
            ps.setString(3, userId);
            ps.setString(4, userId);
            ps.setString(5, userId);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not update read status.", e);
        }
    }

    public int getTotalUnread(String userId) {
        String sql = """
            SELECT COUNT(*) FROM messages m JOIN conversations c ON c.conversation_id = m.conversation_id
            WHERE (c.passenger_id = ? OR c.driver_id = ?) AND m.sender_id <> ? AND m.read_at IS NULL
        """;
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, userId);
            ps.setString(3, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not count unread messages.", e);
        }
    }

    // ------------------------------------------------------------------
    // Writing
    // ------------------------------------------------------------------

    /** True only for a participant, with an active account, while the ride is ACCEPTED. */
    public boolean canSend(String conversationId, String userId) {
        String sql = """
            SELECT 1 FROM conversations c
            JOIN rides r ON r.ride_id = c.ride_id
            JOIN users u ON u.user_id = ?
            WHERE c.conversation_id = ? AND (c.passenger_id = ? OR c.driver_id = ?)
              AND r.status = 'ACCEPTED' AND u.is_active = 1
        """;
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, conversationId);
            ps.setString(3, userId);
            ps.setString(4, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not verify chat access.", e);
        }
    }

    public void sendMessage(String conversationId, String userId, String message) {
        String text = message == null ? "" : message.strip();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Type a message first.");
        }
        if (text.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("Messages can be at most " + MAX_MESSAGE_LENGTH + " characters.");
        }

        Transactions.run("Could not send the message.", connection -> {
            AccessGuard.requireActiveUser(connection, userId, null);
            requireParticipant(connection, conversationId, userId);

            // The ride status is read inside the same transaction that inserts the message.
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT r.status FROM conversations c JOIN rides r ON r.ride_id = c.ride_id
                    WHERE c.conversation_id = ?""")) {
                ps.setString(1, conversationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || !"ACCEPTED".equals(rs.getString(1))) {
                        throw new IllegalArgumentException(
                                "This conversation is read-only because the ride is no longer active.");
                    }
                }
            }
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO messages (message_id, conversation_id, sender_id, message_text, sent_at)
                    VALUES (?, ?, ?, ?, ?)""")) {
                ps.setString(1, UUID.randomUUID().toString());
                ps.setString(2, conversationId);
                ps.setString(3, userId);
                ps.setString(4, text);
                ps.setString(5, LocalDateTime.now().toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    // ------------------------------------------------------------------

    private void requireParticipant(Connection connection, String conversationId, String userId) throws SQLException {
        String sql = "SELECT 1 FROM conversations WHERE conversation_id = ? AND (passenger_id = ? OR driver_id = ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, conversationId);
            ps.setString(2, userId);
            ps.setString(3, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new NotAuthorizedException("You do not have access to this conversation.");
                }
            }
        }
    }
}
