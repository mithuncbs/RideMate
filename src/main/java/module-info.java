module ridemate {

    requires javafx.controls;
    requires javafx.fxml;
    requires java.sql;
    requires java.logging;
    requires org.xerial.sqlitejdbc;

    opens ridemate to javafx.fxml;
    opens ridemate.controllers to javafx.fxml;

    exports ridemate;
}
