package org.matsim.prepare.osm;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.algorithms.TripsToLegsAlgorithm;
import org.matsim.core.router.StageActivityTypeIdentifier;
import org.matsim.core.router.TripStructureUtils;

import java.util.Map;
import java.util.TreeMap;

/**
 * Turns the plans of a run on another network into initial plans for the OSM network (S3 warm start, user
 * decision 2026-09-25): per person only the selected plan, each trip collapsed to one leg of its routing
 * mode, no routes, no activity links and no score, so that MATSim routes everything on the new network and
 * takes the links from the facilities.
 *
 * <p>What the plans carry over is the calibrated 2014 equilibrium: modes, activity chains, locations
 * (facility and coordinate) and activity end times.
 */
public final class OsmWarmStartPlans {

    /** What {@link #prepare} did, for the provenance. */
    public record Summary(int persons, int unselectedPlansRemoved, Map<String, Long> tripsByRoutingMode) {
    }

    /** What would still tie plans to another network: routes, activity links and stage (interaction) activities. */
    public record Leftovers(long routes, long activityLinks, long stageActivities) {

        public boolean isEmpty() {
            return routes == 0 && activityLinks == 0 && stageActivities == 0;
        }
    }

    private OsmWarmStartPlans() {
    }

    public static Summary prepare(Population population) {
        TripsToLegsAlgorithm tripsToLegs = new TripsToLegsAlgorithm(TripStructureUtils.getRoutingModeIdentifier());
        int removed = 0;
        Map<String, Long> tripsByRoutingMode = new TreeMap<>();
        for (Person person : population.getPersons().values()) {
            Plan plan = person.getSelectedPlan();
            if (plan == null) {
                throw new IllegalArgumentException("Person " + person.getId() + " has no selected plan");
            }
            removed += person.getPlans().size() - 1;
            PersonUtils.removeUnselectedPlans(person);
            tripsToLegs.run(plan);
            for (PlanElement element : plan.getPlanElements()) {
                if (element instanceof Activity activity) {
                    if (activity.getFacilityId() == null && activity.getCoord() == null) {
                        throw new IllegalArgumentException("Activity '" + activity.getType() + "' of person "
                                + person.getId() + " has neither a facility nor a coordinate; without its link "
                                + "it could not be located on the OSM network");
                    }
                    activity.setLinkId(null);
                } else if (element instanceof Leg leg) {
                    tripsByRoutingMode.merge(leg.getMode(), 1L, Long::sum);
                }
            }
            plan.setScore(null);
        }
        return new Summary(population.getPersons().size(), removed, tripsByRoutingMode);
    }

    /** Counts the {@link Leftovers} over all plans of all persons; after {@link #prepare} they must all be zero. */
    public static Leftovers leftovers(Population population) {
        long routes = 0;
        long links = 0;
        long stages = 0;
        for (Person person : population.getPersons().values()) {
            for (Plan plan : person.getPlans()) {
                for (PlanElement element : plan.getPlanElements()) {
                    if (element instanceof Leg leg && leg.getRoute() != null) {
                        routes++;
                    } else if (element instanceof Activity activity) {
                        links += activity.getLinkId() != null ? 1 : 0;
                        stages += StageActivityTypeIdentifier.isStageActivity(activity.getType()) ? 1 : 0;
                    }
                }
            }
        }
        return new Leftovers(routes, links, stages);
    }
}
