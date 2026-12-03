package ridemate.models;

public class Admin extends User {

    public Admin(String userId, String name, String email, String phone) {
        super(userId, name, email, phone);
    }

    @Override
    public String getRole() {
        return "Admin";
    }
}
