package ridemate.models;

import java.time.LocalDateTime;

/** One row of the chat sidebar. */
public record ConversationSummary(String conversationId, String rideId, String rideStatus,
                                  String route, String otherUserId, String otherName,
                                  String lastMessage, LocalDateTime lastMessageAt, int unreadCount) {

    public String initials() {
        if (otherName == null || otherName.isBlank()) {
            return "?";
        }
        String[] parts = otherName.trim().split("\\s+");
        String first = parts[0].substring(0, 1);
        String second = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
        return (first + second).toUpperCase();
    }

    /** Used to detect whether the sidebar needs redrawing. */
    public String signature() {
        return conversationId + '|' + rideStatus + '|' + lastMessageAt + '|' + unreadCount + '|' + lastMessage;
    }
}
