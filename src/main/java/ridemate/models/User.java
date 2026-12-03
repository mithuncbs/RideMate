package ridemate.models;

/**
 * Base class for every account. Deliberately holds no password hash:
 * credentials are handled only inside AuthService.
 */
public abstract class User {

    private final String userId;
    private String name;
    private final String email;
    private String phone;
    private boolean active = true;
    private boolean verified;
    private String createdAt;
    private String chatTheme = "LIGHT";

    public User(String userId, String name, String email, String phone) {
        this.userId = userId;
        this.name = name;
        this.email = email;
        this.phone = phone;
    }

    public String getUserId() { return userId; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public boolean isActive() { return active; }
    public boolean isVerified() { return verified; }
    public String getCreatedAt() { return createdAt; }
    public String getChatTheme() { return chatTheme; }

    public void setName(String name) { this.name = name; }
    public void setPhone(String phone) { this.phone = phone; }
    public void setActive(boolean active) { this.active = active; }
    public void setVerified(boolean verified) { this.verified = verified; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public void setChatTheme(String chatTheme) { this.chatTheme = chatTheme; }

    /** Display name of the role: "Passenger", "Driver" or "Admin". */
    public abstract String getRole();

    /** Database value of the role: PASSENGER, DRIVER or ADMIN. */
    public String getRoleCode() {
        return getRole().toUpperCase();
    }

    /** One or two upper-case letters for avatar circles. */
    public String getInitials() {
        if (name == null || name.isBlank()) {
            return "?";
        }
        String[] parts = name.trim().split("\\s+");
        String first = parts[0].substring(0, 1);
        String second = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
        return (first + second).toUpperCase();
    }
}
