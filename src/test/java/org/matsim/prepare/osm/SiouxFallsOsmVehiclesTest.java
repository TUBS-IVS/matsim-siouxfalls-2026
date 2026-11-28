package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.vehicles.MatsimVehicleReader;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.Vehicles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Sioux Falls 2026 car vehicles file: with {@code qsim.vehiclesSource=modeVehicleTypesFromVehiclesData}
 * MATSim creates every person's car from the type named like the mode, so that type must behave like the
 * default vehicle MATSim used so far (spec §4).
 */
class SiouxFallsOsmVehiclesTest {

    @Test
    void theCarTypeEqualsMatsimsDefaultVehicleTypeExceptItsId() {
        Path file = Path.of("scenarios", "siouxfalls-2026").resolve(BuildSiouxFallsOsmVehicles.VEHICLES_FILE);
        assertTrue(Files.isRegularFile(file), "Missing " + file + " - generate it (Sioux Falls 2026 plan, Task 4)");
        Vehicles vehicles = VehicleUtils.createVehiclesContainer();
        new MatsimVehicleReader(vehicles).readFile(file.toString());

        VehicleType car = vehicles.getVehicleTypes().get(Id.create(TransportMode.car, VehicleType.class));
        VehicleType d = VehicleUtils.createDefaultVehicleType();
        assertNotNull(car, "vehicle type 'car' missing");
        assertEquals(1, vehicles.getVehicleTypes().size());
        assertEquals(d.getCapacity().getSeats(), car.getCapacity().getSeats());
        assertEquals(d.getCapacity().getStandingRoom(), car.getCapacity().getStandingRoom());
        assertEquals(d.getLength(), car.getLength());
        assertEquals(d.getWidth(), car.getWidth());
        assertEquals(d.getMaximumVelocity(), car.getMaximumVelocity());
        assertEquals(d.getPcuEquivalents(), car.getPcuEquivalents());
        assertEquals(d.getFlowEfficiencyFactor(), car.getFlowEfficiencyFactor());
        assertEquals(TransportMode.car, car.getNetworkMode());
        assertTrue(vehicles.getVehicles().isEmpty(), "the persons' cars are created by MATSim, not listed in the file");
    }

    @Test
    void theProvenanceNamesTheGeneratorAndTheValuesOfTheFile() throws Exception {
        Path dir = Path.of("scenarios", "siouxfalls-2026");
        Path file = dir.resolve(BuildSiouxFallsOsmVehicles.PROVENANCE_FILE);
        assertTrue(Files.isRegularFile(file), "Missing " + file + " - generate it (Sioux Falls 2026 plan, Task 4)");
        Map<String, String> provenance = Provenance.parse(Files.readString(file));
        Vehicles vehicles = VehicleUtils.createVehiclesContainer();
        new MatsimVehicleReader(vehicles).readFile(dir.resolve(BuildSiouxFallsOsmVehicles.VEHICLES_FILE).toString());

        assertEquals("de.tubs.ptopt.osm.BuildSiouxFallsOsmVehicles", provenance.remove("generator"));
        // the recorded values describe the committed file, not an older generation
        Map<String, String> current = Provenance.parse(BuildSiouxFallsOsmVehicles.provenance(vehicles).toText());
        assertEquals(BuildSiouxFallsOsmVehicles.class.getName(), current.remove("generator"));
        assertEquals(provenance, current);
    }
}
