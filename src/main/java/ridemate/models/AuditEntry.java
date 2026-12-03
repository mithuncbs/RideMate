package ridemate.models;

import java.time.LocalDateTime;

public record AuditEntry(long logId, String adminId, String adminName, String action,
                         String targetUserId, String targetName, String details, LocalDateTime createdAt) {
}
