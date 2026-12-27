package com.m00nreport.reporter;

import com.google.gson.JsonObject;
import com.m00nreport.reporter.fixtures.DynamicFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A @TestFactory is no test: what it returns are the tests.
 *
 * <p>A factory opened as a test is never completed, and the server counts it as failed.</p>
 */
class DynamicTestReportingTest {

    @Test
    @DisplayName("every dynamic test is a result below the name of its factory")
    void everyDynamicTestIsAResult() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.AllPass.class);

        assertEquals(List.of(
                "passed: AllPass > many() > case 0",
                "passed: AllPass > many() > case 1",
                "passed: AllPass > many() > case 2"), run.results());
        assertEquals(List.of(), run.unfinished(), "nothing may be left running");
        assertEquals("passed", run.verdict());

        String file = "com/m00nreport/reporter/fixtures/DynamicFixtures$AllPass.java";
        JsonObject result = run.result("case 0");
        assertEquals(List.of("java", "", file, "AllPass", "many()", "case 0"),
                RecordedRun.strings(result.getAsJsonArray("titlePath")));
        assertEquals(file, result.get("filePath").getAsString());
        assertEquals(0, result.get("retry").getAsInt());
    }

    @Test
    @DisplayName("one failing dynamic test is one failed result with its error")
    void oneFails() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.OneFails.class);

        assertEquals(List.of(
                "failed: OneFails > many() > case 1",
                "passed: OneFails > many() > case 0",
                "passed: OneFails > many() > case 2",
                "passed: OneFails > ok()"), run.results());
        assertTrue(RecordedRun.message(run.result("case 1")).contains("one is wrong"));
        assertEquals(List.of(), run.unfinished());
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("dynamic containers are further segments")
    void containers() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.Containers.class);

        assertEquals(List.of(
                "passed: Containers > tree() > alone",
                "passed: Containers > tree() > numbers > even > two",
                "passed: Containers > tree() > numbers > one"), run.results());
        assertEquals("passed", run.verdict());
    }

    @Test
    @DisplayName("a factory that throws is a failed result under its own name")
    void factoryThrows() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.FactoryThrows.class);

        assertEquals(List.of("failed: FactoryThrows > many()"), run.results());
        assertEquals("no cases", RecordedRun.message(run.result("many()")));
        assertEquals(List.of(), run.unfinished());
        assertEquals("failed", run.verdict());

        assertEquals(List.of(
                "failed: FactoryThrowsHalfway > many()",
                "passed: FactoryThrowsHalfway > many() > case 0",
                "passed: FactoryThrowsHalfway > many() > case 1"),
                RecordedRun.of(DynamicFixtures.FactoryThrowsHalfway.class).results());
    }

    @Test
    @DisplayName("a dynamic container that throws is a failed result where it stands")
    void containerThrows() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.ContainersThrow.class);

        assertEquals(List.of(
                "failed: ContainersThrow > tree() > broken",
                "failed: ContainersThrow > tree() > broken too"), run.results());
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("a @BeforeEach or @AfterEach that throws around a factory fails the factory")
    void hooksAroundTheFactory() {
        RecordedRun setup = RecordedRun.of(DynamicFixtures.SetupThrows.class);
        assertEquals(List.of("failed: SetupThrows > many()"), setup.results());
        assertEquals(List.of(), setup.unfinished());

        RecordedRun teardown = RecordedRun.of(DynamicFixtures.TeardownThrows.class);
        assertEquals(List.of(
                "failed: TeardownThrows > many()",
                "passed: TeardownThrows > many() > case"), teardown.results());
        assertEquals("failed", teardown.verdict());
    }

    @Test
    @DisplayName("a dynamic test that gives up is skipped, whatever words it uses")
    void givesUp() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.GivesUp.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(
                "passed: GivesUp > many() > runs",
                "skipped: GivesUp > many() > aborts",
                "skipped: GivesUp > many() > assumes"), run.results());
        assertEquals("passed", run.verdict());
    }

    @Test
    @DisplayName("a factory without cases reports nothing and fails nothing")
    void noCases() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.NoCases.class);

        assertEquals(List.of(), run.results());
        assertEquals(List.of(), run.unfinished());
        assertEquals("finished", run.verdict());
    }

    @Test
    @DisplayName("two dynamic tests with one name are two results, and no retry of each other")
    void sameNames() {
        RecordedRun run = RecordedRun.of(DynamicFixtures.SameNames.class);

        assertEquals(List.of(
                "failed: SameNames > many() > Attempt 2",
                "passed: SameNames > many() > Attempt 2"), run.results());
        List<JsonObject> sent = run.sent("/test/complete");
        assertNotEquals(RecordedRun.testId(sent.get(0)), RecordedRun.testId(sent.get(1)));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("the factory keeps its display name and its case, failed or not")
    void namedFactory() {
        assertEquals(List.of(
                "failed: Price list > every broken price [TC-32]",
                "passed: Price list > every price [TC-31] > is positive"),
                RecordedRun.of(DynamicFixtures.Named.class).results());
    }

    @Test
    @DisplayName("a step belongs to the dynamic test that made it, in parallel too")
    void steps() {
        for (Map<String, String> parameters : List.of(RecordedRun.AUTODETECT, RecordedRun.PARALLEL)) {
            RecordedRun run = RecordedRun.with(parameters, DynamicFixtures.WithSteps.class);

            assertEquals(9, run.results().size());
            for (int i = 0; i < 8; i++) {
                assertEquals(List.of("add item " + i, "pay"),
                        RecordedRun.steps(run.result("case " + i)));
            }
            assertEquals(List.of("add ordinary item"), RecordedRun.steps(run.result("ordinary()")));
            assertEquals("passed", run.verdict());
        }
    }

    @Test
    @DisplayName("many dynamic tests are sent several at a time, each after its own start, all before run/end")
    void manyDynamicTests() {
        RecordedRun run = RecordedRun.slowly(20, DynamicFixtures.ManyPass.class);

        assertEquals(201, run.results().size());
        assertEquals(List.of(), run.unfinished());
        assertEquals(0, run.sent("/test/complete").stream()
                        .filter(body -> RecordedRun.strings(body.getAsJsonArray("titlePath")).contains("many()")
                                && !"passed".equals(body.get("status").getAsString())).count());
        // One at a time is what makes a factory of thousands take minutes.
        assertTrue(run.mostResultsAtOnce() > 4, "at once: " + run.mostResultsAtOnce());
        // The ordinary test does not wait for its start, as it never did.
        assertTrue(run.earlyResults() <= 1, "before their start: " + run.earlyResults());
        assertTrue(run.paths().lastIndexOf("/api/ingest/v2/test/complete")
                < run.paths().indexOf("/api/ingest/v2/run/end"), "no result may miss the end of the run");
        assertEquals("passed", run.verdict());
    }

    @Test
    @DisplayName("a server that asks for a pause gets it, and loses no result")
    void overTheRequestLimit() {
        RecordedRun run = RecordedRun.limited(150, DynamicFixtures.ManyPass.class);

        assertEquals(201, run.results().size());
        assertEquals("passed", run.verdict());
    }

    @Test
    @DisplayName("a disabled reporter leaves the dynamic tests alone")
    void disabledReporter() {
        RecordedRun run = RecordedRun.disabled(DynamicFixtures.OneFails.class);

        assertEquals(List.of(), run.paths());
        assertEquals(1, run.summary().getTestsFailedCount());
        assertEquals(3, run.summary().getTestsSucceededCount());
    }
}
