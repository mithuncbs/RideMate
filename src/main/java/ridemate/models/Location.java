
package ridemate.models;

public class Location {

    private String locationId;
    private String locationName;
    private double distanceFromBase;
    private boolean active;

    public Location(String locationId, String locationName,
                    double distanceFromBase) {
        this.locationId = locationId;
        this.locationName = locationName;
        this.distanceFromBase = distanceFromBase;
        this.active = true;
    }

    public String getLocationId() { return locationId; }
    public String getLocationName() { return locationName; }
    public double getDistanceFromBase() { return distanceFromBase; }
    public boolean isActive() { return active; }

    public void setLocationName(String locationName) {
        this.locationName = locationName;
    }

    public void setDistanceFromBase(double distanceFromBase) {
        this.distanceFromBase = distanceFromBase;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    @Override
    public String toString() {
        return locationName;
    }
}
