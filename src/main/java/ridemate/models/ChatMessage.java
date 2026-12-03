package ridemate.models;

import java.time.LocalDateTime;

public record ChatMessage(String messageId, String conversationId, String senderId, String senderName,
                          String body, LocalDateTime sentAt, LocalDateTime readAt) {

    public boolean isRead() {
        return readAt != null;
    }
}
