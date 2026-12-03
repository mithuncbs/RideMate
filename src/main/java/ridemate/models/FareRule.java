
package ridemate.models;

public class FareRule {

    private String vehicleType;
    private double baseFare;
    private double perKmRate;
    private double minimumFare;
    private double multiplier;

    public FareRule(String vehicleType, double baseFare,
                    double perKmRate, double minimumFare,
                    double multiplier) {
        this.vehicleType = vehicleType;
        this.baseFare = baseFare;
        this.perKmRate = perKmRate;
        this.minimumFare = minimumFare;
        this.multiplier = multiplier;
    }

    public String getVehicleType() { return vehicleType; }
    public double getBaseFare() { return baseFare; }
    public double getPerKmRate() { return perKmRate; }
    public double getMinimumFare() { return minimumFare; }
    public double getMultiplier() { return multiplier; }

    public void setBaseFare(double value) { baseFare = value; }
    public void setPerKmRate(double value) { perKmRate = value; }
    public void setMinimumFare(double value) { minimumFare = value; }
    public void setMultiplier(double value) { multiplier = value; }
}
