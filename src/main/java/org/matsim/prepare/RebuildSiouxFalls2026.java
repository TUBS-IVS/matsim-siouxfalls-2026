package org.matsim.prepare;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.matsim.prepare.osm.BuildSiouxFallsOsmFacilities;
import org.matsim.prepare.osm.BuildSiouxFallsOsmNetwork;
import org.matsim.prepare.osm.BuildSiouxFallsOsmPopulation;
import org.matsim.prepare.osm.BuildSiouxFallsOsmVehicles;
import org.matsim.prepare.osm.Sha256;
import org.matsim.prepare.transit.BuildSiouxFallsBusNetwork;

/** Rebuilds the runnable base from the pinned OSM extract, the 2014 inputs and the calibrated config. */
public final class RebuildSiouxFalls2026 {

	private RebuildSiouxFalls2026() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 1) {
			throw new IllegalArgumentException("Usage: RebuildSiouxFalls2026 <empty output directory>");
		}
		Path out = Path.of(args[0]);
		Files.createDirectories(out);
		try (Stream<Path> entries = Files.list(out)) {
			if (entries.findAny().isPresent()) {
				throw new IllegalArgumentException("Output directory must be empty: " + out);
			}
		}

		Path base = Path.of("scenarios", "siouxfalls-2026");
		String[] pin = Files.readString(base.resolve("osm-extract.sha256")).strip().split("\\s+", 2);
		Path extract = base.resolve("osm").resolve(pin[1]);
		if (!Sha256.ofFile(extract).equals(pin[0])) {
			throw new IllegalArgumentException("OSM extract differs from osm-extract.sha256: " + extract);
		}
		Path intermediate = out.resolve("intermediate");
		BuildSiouxFallsOsmNetwork.main(new String[] {"--osm", extract.toString(), "--out", intermediate.toString()});
		BuildSiouxFallsBusNetwork.write(intermediate.resolve("network-car.xml.gz"), intermediate);

		Path historicalNetwork = intermediate.resolve("network.xml.gz");
		Path historicalSchedule = intermediate.resolve("transitSchedule.xml.gz");
		BuildSiouxFallsOsmFacilities.write(historicalNetwork, out);
		Path terminalNetwork = intermediate.resolve("terminal-network.xml.gz");
		ExtendRouteToTerminal.main(new String[] {historicalNetwork.toString(), historicalSchedule.toString(),
			terminalNetwork.toString(), intermediate.resolve("terminal-schedule.xml.gz").toString()});
		Path timetable = Files.copy(base.resolve("transitSchedule.xml.gz"), out.resolve("transitSchedule.xml.gz"));
		ApplyHubTimetable.main(new String[] {terminalNetwork.toString(), timetable.toString(), out.resolve("network.xml.gz").toString()});

		String[] outputOption = {"--out", out.toString()};
		BuildSiouxFallsOsmPopulation.main(outputOption);
		BuildSiouxFallsOsmVehicles.main(outputOption);
		Files.copy(Path.of("scenarios", "siouxfalls-2014", "Siouxfalls_vehicles.xml"), out.resolve("Siouxfalls_vehicles.xml"));
		Files.copy(base.resolve("config.xml"), out.resolve("config.xml"));
	}
}
