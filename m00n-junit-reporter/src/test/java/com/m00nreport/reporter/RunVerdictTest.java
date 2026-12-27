package com.m00nreport.reporter;

import com.m00nreport.reporter.fixtures.ContainerFixtures;
import com.m00nreport.reporter.fixtures.VerdictFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The status in run/end is JUnit's own verdict, neither better nor worse.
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
        assertEquals("failed", run.verdict());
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
        RecordedRun run = RecordedRun.of(VerdictFixtures.UsesALauncher.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(
                "passed: UsesALauncher > a_startsIt()",
                "passed: UsesALauncher > b_comesAfter()"), run.results());
        assertEquals("passed", run.verdict());
        assertTrue(run.paths().get(run.paths().size() - 1).endsWith("/run/end"),
                "the run must stay open for the tests that follow: " + run.paths());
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
    @DisplayName("a failure in a class the extension does not watch still fails the launch")
    void withoutTheExtension() {
        RecordedRun run = RecordedRun.with(Map.of(), VerdictFixtures.Fails.class);

        assertTrue(run.junitFailed());
        assertEquals(List.of(), run.results());
        assertEquals("failed", run.verdict());
    }
}
