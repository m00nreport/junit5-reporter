package com.m00nreport.reporter;

import com.google.gson.JsonObject;
import com.m00nreport.reporter.fixtures.ContainerFixtures;
import com.m00nreport.reporter.fixtures.DynamicFixtures;
import com.m00nreport.reporter.fixtures.ForeignFixtures;
import com.m00nreport.reporter.fixtures.VerdictFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every status is JUnit's own verdict, neither better nor worse: that of a test and that of the run.
 *
 * <p>Retries are real @RetryingTest retries: how JUnit Pioneer ends a failed attempt is what tells
 * it from a failed test.</p>
 */
class RunVerdictTest {

    private static RecordedRun flakyAnd(Class<?> other) {
        VerdictFixtures.Flaky.attempts = 0;
        return RecordedRun.of(VerdictFixtures.Flaky.class, other);
    }

    @Test
    @DisplayName("a test that passed on its retry leaves the launch passed")
    void greenAfterARetry() {
        RecordedRun run = flakyAnd(ContainerFixtures.Fine.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(
                "failed: Flaky > Flaky",
                "passed: Fine > ok()",
                "passed: Flaky > Flaky #1"), run.results());
        assertEquals("passed", run.verdict());
    }

    @Test
    @DisplayName("a test that failed every attempt fails the launch")
    void neverRecovers() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.NeverRecovers.class);

        assertEquals(List.of(
                "failed: NeverRecovers > Broken",
                "failed: NeverRecovers > Broken #1"), run.results());
        // The error of the test, not the sentence JUnit Pioneer wraps around it.
        for (JsonObject attempt : run.sent("/test/complete")) {
            assertEquals("every attempt", RecordedRun.message(attempt));
        }
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("an attempt that its teardown failed names the teardown, not the repeated body")
    void teardownOfAnAttempt() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.RetryWithBadTeardown.class);

        assertEquals(2, run.summary().getTestsFailedCount(), "the premise: JUnit failed both");
        List<JsonObject> attempts = run.sent("/test/complete");
        assertEquals("the teardown", RecordedRun.message(attempts.get(0)));
        assertEquals("the body", RecordedRun.message(attempts.get(1)));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("a retry that gives up is skipped, and the attempt before it stays failed")
    void retryGivesUp() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.RetryGivesUp.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(
                "failed: RetryGivesUp > Flaky",
                "skipped: RetryGivesUp > Flaky #1"), run.results());
        assertEquals("finished", run.verdict());

        List<JsonObject> attempts = run.sent("/test/complete");
        assertEquals("first attempt", RecordedRun.message(attempts.get(0)));
        assertEquals("no database any more", RecordedRun.message(attempts.get(1)));
    }

    @Test
    @DisplayName("a test that gave up is skipped with its reason, whatever words it uses")
    void givesUp() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.GivesUp.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(
                "skipped: GivesUp > aborts()",
                "skipped: GivesUp > abortsWithACause()",
                "skipped: GivesUp > assumes()"), run.results());
        assertEquals("Assumption failed: no network", RecordedRun.message(run.result("assumes()")));
        assertEquals("no database", RecordedRun.message(run.result("aborts()")));
        assertEquals("no license", RecordedRun.message(run.result("abortsWithACause()")));

        // Nothing repeats an attempt whose @BeforeEach gave up, retrying test or not.
        RecordedRun setup = RecordedRun.of(VerdictFixtures.SetupGivesUp.class);
        assertFalse(setup.junitFailed());
        assertEquals(List.of("skipped: SetupGivesUp > Never runs"), setup.results());
    }

    @Test
    @DisplayName("a test that is expected to fail is skipped while it does, and failed once it passes")
    void expectedToFail() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.KnownBug.class);

        assertEquals(List.of("failed: KnownBug > fixed()", "skipped: KnownBug > broken()"), run.results());
        assertEquals("ticket 42 is open", RecordedRun.message(run.result("broken()")));
        assertTrue(run.result("broken()").getAsJsonObject("error").get("stack").getAsString()
                .contains("still broken"), "the known failure stays readable");
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("an exception that an extension handled is what the extension made of it")
    void handledByAnExtension() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.Forgiven.class);

        assertEquals(1, run.summary().getTestsFailedCount(), "the premise: only one test failed");
        assertEquals(List.of(
                "failed: Forgiven > broken()",
                "passed: Forgiven > forgiven()",
                "skipped: Forgiven > abandoned()"), run.results());
        assertEquals("abandoned by an extension", RecordedRun.message(run.result("abandoned()")));
    }

    @Test
    @DisplayName("a test that JUnit failed after its body is never passed")
    void failedAfterwards() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.FailedAfterwards.class);

        assertEquals(List.of("failed: FailedAfterwards > bodyPasses()"), run.results());
        assertEquals("leaked a connection", RecordedRun.message(run.result("bodyPasses()")));
    }

    @Test
    @DisplayName("a dynamic test follows JUnit as well, whatever an extension around it decides")
    void dynamicTestUnderAnotherExtension() {
        RecordedRun run = RecordedRun.with(Map.of(), VerdictFixtures.Overruled.class);

        assertEquals(1, run.summary().getTestsFailedCount());
        assertEquals(List.of(
                "failed: Overruled > many() > condemned",
                "passed: Overruled > many() > forgiven"), run.results());
        assertEquals("condemned by an extension", RecordedRun.message(run.result("condemned")));
        assertEquals(List.of(), run.unfinished());
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("an extension registered both ways reports every test once")
    void registeredTwice() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.RegisteredTwice.class);

        assertEquals(List.of(
                "failed: RegisteredTwice > broken()",
                "passed: RegisteredTwice > ok()"), run.results());
        assertEquals(List.of(), run.unfinished());
    }

    @Test
    @DisplayName("a recovered test hides no failure beside it")
    void flakyBesideAFailure() {
        assertEquals("failed", flakyAnd(VerdictFixtures.Fails.class).verdict());
        assertEquals("failed", flakyAnd(ContainerFixtures.BeforeAllThrows.class).verdict());
        assertEquals("failed", RecordedRun.of(VerdictFixtures.FlakyWithBadTeardown.class).verdict());
    }

    @Test
    @DisplayName("two invocations with one name are no retry: either failure fails the launch")
    void sameNameIsNoRetry() {
        RecordedRun first = RecordedRun.of(VerdictFixtures.FailsThenPasses.class);
        assertEquals(List.of(
                "failed: FailsThenPasses > adds",
                "passed: FailsThenPasses > adds"), first.results());
        assertEquals("failed", first.verdict());

        RecordedRun last = RecordedRun.of(VerdictFixtures.PassesThenFails.class);
        assertEquals(List.of(
                "failed: PassesThenFails > adds",
                "passed: PassesThenFails > adds"), last.results());
        assertEquals("failed", last.verdict());

        RecordedRun repeated = RecordedRun.of(VerdictFixtures.OneRepetitionFails.class);
        assertEquals(List.of(
                "failed: OneRepetitionFails > again",
                "passed: OneRepetitionFails > again",
                "passed: OneRepetitionFails > again"), repeated.results());
        assertEquals("failed", repeated.verdict());
    }

    @Test
    @DisplayName("a green run is passed, and one that ran nothing is finished")
    void greenRuns() {
        assertEquals("passed", RecordedRun.of(ContainerFixtures.Fine.class).verdict());

        RecordedRun skipped = RecordedRun.of(VerdictFixtures.OnlyDisabled.class);
        assertEquals(List.of("skipped: OnlyDisabled > off()"), skipped.results());
        assertEquals("finished", skipped.verdict());
    }

    @Test
    @DisplayName("a test that failed in its constructor is a failed result too")
    void constructorThrows() {
        // The test before it failed on the same thread, which must not be mistaken for this one.
        RecordedRun run = RecordedRun.of(VerdictFixtures.ConstructorThrows.class);

        assertEquals(List.of(
                "failed: ConstructorThrows > a_fails()",
                "failed: ConstructorThrows > b_neverRuns()"), run.results());
        assertEquals("no instance", RecordedRun.message(run.result("b_neverRuns()")));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("a launcher used inside a test neither fails nor closes the run around it")
    void launcherInsideATest() {
        for (Map<String, String> parameters : List.of(RecordedRun.AUTODETECT, RecordedRun.PARALLEL)) {
            testsInsideATest("StartsALauncher",
                    RecordedRun.with(parameters, ForeignFixtures.StartsALauncher.class));
        }
    }

    @Test
    @DisplayName("neither does EngineTestKit, which has no listener to close what it opened")
    void testKitInsideATest() {
        for (Map<String, String> parameters : List.of(RecordedRun.AUTODETECT, RecordedRun.PARALLEL)) {
            testsInsideATest("StartsATestKit",
                    RecordedRun.with(parameters, ForeignFixtures.StartsATestKit.class));
        }
    }

    private static void testsInsideATest(String suite, RecordedRun run) {
        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of("passed: " + suite + " > inner()", "passed: " + suite + " > ok()"),
                run.results());
        assertEquals(List.of(), run.unfinished());
        // The tests inside ran on the thread of this one, and must not end its steps.
        assertEquals(List.of("before", "after"), RecordedRun.steps(run.result("inner()")));
        assertEquals("passed", run.verdict());
        assertTrue(run.paths().lastIndexOf("/api/ingest/v2/test/complete")
                        < run.paths().indexOf("/api/ingest/v2/run/end"),
                "the run must stay open for the tests that follow: " + run.paths());
    }

    @Test
    @DisplayName("classes run through a suite are reported like any other, in parallel too")
    void throughASuite() {
        for (Map<String, String> parameters : List.of(RecordedRun.AUTODETECT, RecordedRun.PARALLEL)) {
            RecordedRun run = RecordedRun.with(parameters, ForeignFixtures.InASuite.class);

            assertEquals(List.of(
                    "failed: FailsThenPasses > adds",
                    "failed: Inner > Class setup failed",
                    "failed: NeverRecovers > Broken",
                    "failed: NeverRecovers > Broken #1",
                    "failed: OuterTeardownThrows > Class teardown failed",
                    "passed: Containers > tree() > alone",
                    "passed: Containers > tree() > numbers > even > two",
                    "passed: Containers > tree() > numbers > one",
                    "passed: FailsThenPasses > adds",
                    "passed: Inner > innerOk()",
                    "passed: NestedSetupThrows > outerOk()",
                    "skipped: OnlyDisabled > off()"), run.results());
            assertEquals(List.of(), run.unfinished());
            assertEquals("failed", run.verdict());
        }
    }

    @Test
    @DisplayName("a test that leaves its thread interrupted is reported all the same")
    void interruptedThread() {
        RecordedRun run = RecordedRun.of(VerdictFixtures.LeavesTheFlag.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(
                "passed: LeavesTheFlag > a_interrupted()",
                "passed: LeavesTheFlag > b_dynamic() > one",
                "passed: LeavesTheFlag > b_dynamic() > two",
                "passed: LeavesTheFlag > c_interruptedAsWell()"), run.results());
        assertEquals(List.of(), run.unfinished());
        assertEquals("passed", run.verdict());
    }

    @Test
    @DisplayName("a test that JUnit fails while preparing it is a failed result under its own name")
    void failsInPreparation() {
        RecordedRun run = RecordedRun.of(ForeignFixtures.FailsInPreparation.class);

        assertEquals(List.of(
                "failed: FailsInPreparation > bad",
                "failed: FailsInPreparation > broken()",
                "passed: FailsInPreparation > good",
                "passed: FailsInPreparation > ok()"), run.results());
        assertTrue(run.result("broken()").getAsJsonObject("error").get("stack").getAsString()
                .contains("the extension broke"));
        String file = "com/m00nreport/reporter/fixtures/ForeignFixtures$FailsInPreparation.java";
        assertEquals(List.of("java", "", file, "FailsInPreparation", "broken()"),
                RecordedRun.strings(run.result("broken()").getAsJsonArray("titlePath")));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("a second launch in the same JVM starts with a clean slate")
    void twoLaunchesInOneJvm() {
        RecordedRun runs = RecordedRun.oneAfterAnother(
                ContainerFixtures.AfterAllThrows.class,
                ContainerFixtures.Fine.class,
                VerdictFixtures.ConstructorThrows.class,
                VerdictFixtures.ConstructorThrows.class);

        assertEquals(List.of("failed", "passed", "failed", "failed"), runs.verdicts());
        // The same two tests fail the same way in both of the last launches.
        assertEquals(List.of(
                "failed: AfterAllThrows > Class teardown failed",
                "failed: ConstructorThrows > a_fails()",
                "failed: ConstructorThrows > a_fails()",
                "failed: ConstructorThrows > b_neverRuns()",
                "failed: ConstructorThrows > b_neverRuns()",
                "passed: AfterAllThrows > ok()",
                "passed: Fine > ok()"), runs.results());
    }

    @Test
    @DisplayName("a failure in a class the extension does not watch is reported, so the red has a reason")
    void withoutTheExtension() {
        RecordedRun run = RecordedRun.with(Map.of(),
                VerdictFixtures.Fails.class, VerdictFixtures.NeverRecovers.class,
                VerdictFixtures.FailsThenPasses.class, DynamicFixtures.OneFails.class);

        // The titles and the retry are the ones the extension would have sent.
        assertEquals(List.of(
                "failed: Fails > broken()",
                "failed: FailsThenPasses > adds",
                "failed: NeverRecovers > Broken #1",
                "failed: OneFails > many() > case 1"), run.results());
        assertEquals("failed", run.verdict());
    }
}
