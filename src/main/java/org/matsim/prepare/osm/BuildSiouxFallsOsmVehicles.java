package org.matsim.prepare.osm;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.vehicles.MatsimVehicleWriter;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.Vehicles;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * Writes the Sioux Falls 2026 car vehicles file: one vehicle type {@code car} with the values of MATSim's
 * default vehicle type ({@code VehicleUtils.createDefaultVehicleType}, tag 2026.0). With
 * {@code qsim.vehiclesSource=modeVehicleTypesFromVehiclesData} (a VSP default, spec §4) MATSim creates
 * every person's car from this type, so cars behave as with the former {@code defaultVehicle} source.
 * Transit vehicles stay in {@code scenarios/siouxfalls-2014/Siouxfalls_vehicles.xml}.
 *
 * <p>Run: {@code java -cp target/matsim-siouxfalls-2026-VERSION-runner.jar org.matsim.prepare.osm.BuildSiouxFallsOsmVehicles [--out <dir>]}.
 */
public final class BuildSiouxFallsOsmVehicles {

    static final String VEHICLES_FILE = "vehicles.xml";
    static final String PROVENANCE_FILE = "vehicles.provenance.txt";

    private BuildSiouxFallsOsmVehicles() {
    }

    public static void main(String[] args) {
        Path out = BuildSiouxFallsOsmFacilities.outputDirectory(args);
        Vehicles vehicles = VehicleUtils.createVehiclesContainer();
        vehicles.addVehicleType(carType());
        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create " + out.toAbsolutePath(), e);
        }
        new MatsimVehicleWriter(vehicles).writeFile(out.resolve(VEHICLES_FILE).toString());
        String provenance = provenance(vehicles).toText();
        try {
            Files.writeString(out.resolve(PROVENANCE_FILE), provenance);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write " + out.resolve(PROVENANCE_FILE).toAbsolutePath(), e);
        }
        System.out.print(provenance);
    }

    /**
     * Generator, source and the values of every vehicle type. There is no input file and no output hash:
     * git's line-ending conversion may change the bytes of this text file on checkout.
     */
    static Provenance provenance(Vehicles vehicles) {
        Provenance p = new Provenance()
                .put("generator", BuildSiouxFallsOsmVehicles.class.getName())
                .put("source", "VehicleUtils.createDefaultVehicleType() of MATSim 2026.0, under the id of its network mode");
        vehicles.getVehicleTypes().values().stream()
                .sorted(Comparator.comparing(t -> t.getId().toString()))
                .forEach(t -> {
                    String k = "type_" + t.getId() + "_";
                    p.put(k + "seats", t.getCapacity().getSeats())
                            .put(k + "standing_room", t.getCapacity().getStandingRoom())
                            .put(k + "length_meters", t.getLength())
                            .put(k + "width_meters", t.getWidth())
                            .put(k + "maximum_velocity_meters_per_second", t.getMaximumVelocity())
                            .put(k + "pcu_equivalents", t.getPcuEquivalents())
                            .put(k + "flow_efficiency_factor", t.getFlowEfficiencyFactor())
                            .put(k + "network_mode", t.getNetworkMode());
                });
        return p.put("vehicles_listed", vehicles.getVehicles().size());
    }

    /** MATSim's default vehicle type under the id of the mode it serves. */
    static VehicleType carType() {
        VehicleType d = VehicleUtils.createDefaultVehicleType();
        VehicleType car = VehicleUtils.createVehicleType(Id.create(TransportMode.car, VehicleType.class));
        car.getCapacity().setSeats(d.getCapacity().getSeats());
        car.getCapacity().setStandingRoom(d.getCapacity().getStandingRoom());
        car.setLength(d.getLength());
        car.setWidth(d.getWidth());
        car.setMaximumVelocity(d.getMaximumVelocity());
        car.setPcuEquivalents(d.getPcuEquivalents());
        car.setFlowEfficiencyFactor(d.getFlowEfficiencyFactor());
        car.setNetworkMode(d.getNetworkMode());
        return car;
    }
}
