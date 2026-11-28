package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.facilities.ActivityFacility;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildSiouxFallsOsmPopulationTest {

    @Test
    void everyPersonGetsTheSubpopulationAndThePlansStayTheSame() {
        Population population = population();
        String before = BuildSiouxFallsOsmPopulation.plansFingerprint(population);

        BuildSiouxFallsOsmPopulation.assignSubpopulation(population);

        for (Person person : population.getPersons().values()) {
            assertEquals("person", PopulationUtils.getSubpopulation(person), person.getId().toString());
        }
        assertEquals(before, BuildSiouxFallsOsmPopulation.plansFingerprint(population));
    }

    @Test
    void thePlansFingerprintSeesAChangedEndTimeAndAChangedPersonAttribute() {
        Population population = population();
        String before = BuildSiouxFallsOsmPopulation.plansFingerprint(population);

        Activity home = (Activity) population.getPersons().get(Id.createPersonId("worker")).getSelectedPlan()
                .getPlanElements().get(0);
        home.setEndTime(7 * 3600.0 + 60);
        String changedTime = BuildSiouxFallsOsmPopulation.plansFingerprint(population);
        home.setEndTime(7 * 3600.0);
        population.getPersons().get(Id.createPersonId("worker")).getAttributes().putAttribute("carAvail", "never");

        assertNotEquals(before, changedTime);
        assertNotEquals(before, BuildSiouxFallsOsmPopulation.plansFingerprint(population));
    }

    @Test
    void aPersonOfAnotherSubpopulationIsRejectedByItsId() {
        Population population = population();
        PopulationUtils.putSubpopulation(population.getPersons().get(Id.createPersonId("worker")), "freight");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BuildSiouxFallsOsmPopulation.assignSubpopulation(population));
        assertTrue(e.getMessage().contains("worker") && e.getMessage().contains("freight"), e.getMessage());
    }

    /** A worker with a home - car - work - car - home plan and a car availability attribute, and a person without plans. */
    private static Population population() {
        Population population = PopulationUtils.createPopulation(ConfigUtils.createConfig());
        Person worker = population.getFactory().createPerson(Id.createPersonId("worker"));
        worker.getAttributes().putAttribute("carAvail", "always");
        Plan plan = population.getFactory().createPlan();
        Activity home = PopulationUtils.createActivityFromCoord("home", new Coord(100, 200));
        home.setFacilityId(Id.create("homeFacility", ActivityFacility.class));
        home.setEndTime(7 * 3600.0);
        plan.addActivity(home);
        plan.addLeg(PopulationUtils.createLeg("car"));
        Activity work = PopulationUtils.createActivityFromCoord("work", new Coord(900, 200));
        work.setFacilityId(Id.create("workFacility", ActivityFacility.class));
        work.setEndTime(16 * 3600.0);
        plan.addActivity(work);
        plan.addLeg(PopulationUtils.createLeg("car"));
        Activity back = PopulationUtils.createActivityFromCoord("home", new Coord(100, 200));
        back.setFacilityId(Id.create("homeFacility", ActivityFacility.class));
        plan.addActivity(back);
        worker.addPlan(plan);
        worker.setSelectedPlan(plan);
        population.addPerson(worker);
        population.addPerson(population.getFactory().createPerson(Id.createPersonId("withoutPlans")));
        return population;
    }
}
