package ridemate.models;

public class Passenger extends User {

    public Passenger(String userId, String name, String email, String phone) {
        super(userId, name, email, phone);
    }

    @Override
    public String getRole() {
        return "Passenger";
    }
}
