package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.facilities.ActivityFacility;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OsmWarmStartPlansTest {

    @Test
    void onlyTheSelectedPlanRemainsUnscoredWithEachTripAsOneLegWithoutRouteOrLink() {
        Population population = population();

        OsmWarmStartPlans.prepare(population);

        Person person = population.getPersons().get(Id.createPersonId("p"));
        assertEquals(1, person.getPlans().size());
        Plan plan = person.getSelectedPlan();
        assertNull(plan.getScore());
        List<PlanElement> elements = plan.getPlanElements();
        assertEquals(5, elements.size(), elements.toString());
        assertEquals(List.of("home", "car", "work", "pt", "home"), elements.stream()
                .map(e -> e instanceof Activity a ? a.getType() : ((Leg) e).getMode()).toList());
        for (PlanElement e : elements) {
            if (e instanceof Leg leg) {
                assertNull(leg.getRoute(), leg.toString());
                assertEquals(leg.getMode(), TripStructureUtils.getRoutingMode(leg));
            } else {
                assertNull(((Activity) e).getLinkId(), e.toString());
            }
        }
    }

    @Test
    void facilitiesCoordinatesAndEndTimesAreKept() {
        Population population = population();

        OsmWarmStartPlans.prepare(population);

        Activity home = (Activity) population.getPersons().get(Id.createPersonId("p")).getSelectedPlan().getPlanElements().get(0);
        assertEquals("homeFacility", home.getFacilityId().toString());
        assertEquals(new Coord(10, 20), home.getCoord());
        assertEquals(7 * 3600.0, home.getEndTime().seconds());
    }

    @Test
    void theSummaryCountsPersonsAndTripsByRoutingMode() {
        Population population = population();

        OsmWarmStartPlans.Summary summary = OsmWarmStartPlans.prepare(population);

        assertEquals(1, summary.persons());
        assertEquals(1, summary.unselectedPlansRemoved());
        assertEquals(Map.of("car", 1L, "pt", 1L), summary.tripsByRoutingMode());
    }

    @Test
    void leftoversCountRoutesActivityLinksAndStageActivities() {
        Population population = population();

        // both plans: 4 + 1 routes, 5 + 2 activities with a link, 2 pt stage activities
        assertEquals(new OsmWarmStartPlans.Leftovers(5, 7, 2), OsmWarmStartPlans.leftovers(population));
        OsmWarmStartPlans.prepare(population);
        assertEquals(new OsmWarmStartPlans.Leftovers(0, 0, 0), OsmWarmStartPlans.leftovers(population));
    }

    @Test
    void anActivityWithoutFacilityOrCoordinateIsRejected() {
        Population population = PopulationUtils.createPopulation(ConfigUtils.createConfig());
        Person person = population.getFactory().createPerson(Id.createPersonId("linkOnly"));
        Plan plan = population.getFactory().createPlan();
        Activity home = PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("l1"));
        home.setEndTime(7 * 3600.0);
        plan.addActivity(home);
        plan.addLeg(PopulationUtils.createLeg("walk"));
        plan.addActivity(PopulationUtils.createActivityFromLinkId("home", Id.createLinkId("l1")));
        person.addPlan(plan);
        person.setSelectedPlan(plan);
        population.addPerson(person);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> OsmWarmStartPlans.prepare(population));
        assertTrue(e.getMessage().contains("linkOnly"), e.getMessage());
    }

    /** One person: a selected plan home - car - work - pt trip with stages - home, with routes, links and a score, and an unselected plan. */
    private static Population population() {
        Population population = PopulationUtils.createPopulation(ConfigUtils.createConfig());
        Person person = population.getFactory().createPerson(Id.createPersonId("p"));

        Plan selected = population.getFactory().createPlan();
        Activity home = activity("home", "homeFacility", 10, 20, "l1");
        home.setEndTime(7 * 3600.0);
        selected.addActivity(home);
        selected.addLeg(leg("car", RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("l1"), Id.createLinkId("l2"))));
        Activity work = activity("work", "workFacility", 500, 20, "l2");
        work.setEndTime(16 * 3600.0);
        selected.addActivity(work);
        selected.addLeg(leg("walk", "pt", RouteUtils.createGenericRouteImpl(Id.createLinkId("l2"), Id.createLinkId("s1"))));
        selected.addActivity(PopulationUtils.createStageActivityFromCoordLinkIdAndModePrefix(new Coord(480, 0), Id.createLinkId("s1"), "pt"));
        selected.addLeg(leg("pt", RouteUtils.createGenericRouteImpl(Id.createLinkId("s1"), Id.createLinkId("s2"))));
        selected.addActivity(PopulationUtils.createStageActivityFromCoordLinkIdAndModePrefix(new Coord(20, 0), Id.createLinkId("s2"), "pt"));
        selected.addLeg(leg("walk", "pt", RouteUtils.createGenericRouteImpl(Id.createLinkId("s2"), Id.createLinkId("l1"))));
        selected.addActivity(activity("home", "homeFacility", 10, 20, "l1"));
        selected.setScore(123.4);

        Plan unselected = population.getFactory().createPlan();
        Activity home2 = activity("home", "homeFacility", 10, 20, "l1");
        home2.setEndTime(8 * 3600.0);
        unselected.addActivity(home2);
        unselected.addLeg(leg("walk", RouteUtils.createGenericRouteImpl(Id.createLinkId("l1"), Id.createLinkId("l1"))));
        unselected.addActivity(activity("home", "homeFacility", 10, 20, "l1"));
        unselected.setScore(99.0);

        person.addPlan(selected);
        person.addPlan(unselected);
        person.setSelectedPlan(selected);
        population.addPerson(person);
        return population;
    }

    private static Activity activity(String type, String facility, double x, double y, String link) {
        Activity a = PopulationUtils.createActivityFromCoordAndLinkId(type, new Coord(x, y), Id.createLinkId(link));
        a.setFacilityId(Id.create(facility, ActivityFacility.class));
        return a;
    }

    private static Leg leg(String mode, org.matsim.api.core.v01.population.Route route) {
        return leg(mode, mode, route);
    }

    private static Leg leg(String mode, String routingMode, org.matsim.api.core.v01.population.Route route) {
        Leg leg = PopulationUtils.createLeg(mode);
        TripStructureUtils.setRoutingMode(leg, routingMode);
        leg.setRoute(route);
        return leg;
    }
}
