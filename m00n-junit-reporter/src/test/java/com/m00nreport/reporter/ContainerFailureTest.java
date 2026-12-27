package com.m00nreport.reporter;

import com.google.gson.JsonObject;
import com.m00nreport.reporter.fixtures.ContainerFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A failure that belongs to no test is a result of its own.
 *
 * <p>JUnit fails the class, the method or the engine, and the build with it, while every test that
 * was reported passed. The launch has to be red too, and to say why.</p>
 */
class ContainerFailureTest {

    @Test
    @DisplayName("a failing @BeforeAll is one failed result beside the tests of its class")
    void failingBeforeAll() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.BeforeAllThrows.class);

        assertEquals(List.of("failed: BeforeAllThrows > Class setup failed"), run.results());
        assertEquals("failed", run.verdict());

        JsonObject result = run.result("Class setup failed");
        String file = "com/m00nreport/reporter/fixtures/ContainerFixtures$BeforeAllThrows.java";
        assertEquals(List.of("java", "", file, "BeforeAllThrows", "Class setup failed"),
                RecordedRun.strings(result.getAsJsonArray("titlePath")));
        assertEquals(file, result.get("filePath").getAsString());
        assertEquals("early", RecordedRun.message(result));
        assertEquals("IllegalStateException",
                result.getAsJsonObject("error").get("name").getAsString());
        assertTrue(result.getAsJsonObject("error").get("stack").getAsString().contains("early("),
                "the stack must lead to the hook");
    }

    @Test
    @DisplayName("a failing @AfterAll is reported and leaves the passed test passed")
    void failingAfterAll() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.AfterAllThrows.class);

        assertEquals(List.of(
                "failed: AfterAllThrows > Class teardown failed",
                "passed: AfterAllThrows > ok()"), run.results());
        assertEquals("late", RecordedRun.message(run.result("Class teardown failed")));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("a setup and a teardown that both fail are one failure of the class")
    void bothFail() {
        // JUnit reports the class once, with the second failure suppressed inside the first.
        RecordedRun run = RecordedRun.of(ContainerFixtures.BothThrow.class);

        assertEquals(List.of("failed: BothThrow > Class setup failed"), run.results());
        assertTrue(run.result("Class setup failed").getAsJsonObject("error").get("stack")
                .getAsString().contains("late"));
    }

    @Test
    @DisplayName("a teardown behind nothing but disabled tests is still a teardown")
    void teardownBehindDisabledTests() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.AfterAllThrowsBehindDisabled.class);

        assertEquals(List.of(
                "failed: AfterAllThrowsBehindDisabled > Class teardown failed",
                "skipped: AfterAllThrowsBehindDisabled > off()"), run.results());
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("the class goes by the name its tests go by, and the phrase stays fixed")
    void displayNameOfTheClass() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.Named.class);

        assertEquals(List.of(
                "failed: Checkout page > Class teardown failed",
                "passed: Checkout page > ok() [TC-7]"), run.results());
    }

    @Test
    @DisplayName("an exception without a message keeps its name and stack")
    void noMessage() {
        JsonObject result = RecordedRun.of(ContainerFixtures.NoMessage.class).result("Class setup failed");

        assertNull(RecordedRun.message(result));
        assertEquals("IllegalStateException",
                result.getAsJsonObject("error").get("name").getAsString());
    }

    @Test
    @DisplayName("a setup that gives up on an assumption is no failure")
    void abortedSetup() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.BeforeAllAborts.class);

        assertFalse(run.junitFailed(), "the premise: JUnit calls this build green");
        assertEquals(List.of(), run.results());
        assertEquals("finished", run.verdict());
    }

    @Test
    @DisplayName("nested classes: the failure belongs to the class whose hook threw")
    void nestedClasses() {
        assertEquals(List.of(
                "failed: Inner > Class setup failed",
                "passed: NestedSetupThrows > outerOk()"),
                RecordedRun.of(ContainerFixtures.NestedSetupThrows.class).results());

        assertEquals(List.of("failed: OuterSetupThrows > Class setup failed"),
                RecordedRun.of(ContainerFixtures.OuterSetupThrows.class).results());

        assertEquals(List.of(
                "failed: OuterTeardownThrows > Class teardown failed",
                "passed: Inner > innerOk()"),
                RecordedRun.of(ContainerFixtures.OuterTeardownThrows.class).results());
    }

    @Test
    @DisplayName("PER_CLASS: the constructor and both hooks")
    void perClassLifecycle() {
        assertEquals(List.of("failed: PerClassConstructorThrows > Class setup failed"),
                RecordedRun.of(ContainerFixtures.PerClassConstructorThrows.class).results());

        assertEquals(List.of("failed: PerClassSetupThrows > Class setup failed"),
                RecordedRun.of(ContainerFixtures.PerClassSetupThrows.class).results());

        assertEquals(List.of(
                "failed: PerClassTeardownThrows > Class teardown failed",
                "passed: PerClassTeardownThrows > ok()"),
                RecordedRun.of(ContainerFixtures.PerClassTeardownThrows.class).results());
    }

    @Test
    @DisplayName("a @MethodSource that throws fails the method under its own name")
    void argumentsThrow() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.ArgumentsThrow.class);

        assertEquals(List.of(
                "failed: ArgumentsThrow > adds(int)",
                "passed: ArgumentsThrow > ok()"), run.results());
        assertEquals("no numbers", RecordedRun.message(run.result("adds(int)")));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("arguments that run out halfway keep the invocations that ran")
    void argumentsThrowHalfway() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.ArgumentsThrowHalfway.class);

        assertEquals(List.of(
                "failed: ArgumentsThrowHalfway > adds(int)",
                "passed: ArgumentsThrowHalfway > adds 1",
                "passed: ArgumentsThrowHalfway > adds 2"), run.results());
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("a method that failed before its invocations keeps its name and its case")
    void namedMethodWithACase() {
        assertEquals(List.of("failed: NoArguments > adds two numbers [TC-12]"),
                RecordedRun.of(ContainerFixtures.NoArguments.class).results());

        // One case per invocation: with no invocation there is no case to blame.
        assertEquals(List.of("failed: CasePerInvocation > adds(int)"),
                RecordedRun.of(ContainerFixtures.CasePerInvocation.class).results());
    }

    @Test
    @DisplayName("a global resource that fails to close is a failure of the engine")
    void globalTeardown() {
        RecordedRun run = RecordedRun.of(ContainerFixtures.GlobalTeardownThrows.class);

        assertTrue(run.junitFailed(), "the premise: JUnit fails the build for it");
        assertEquals(List.of(
                "failed: JUnit Jupiter > Teardown failed",
                "passed: GlobalTeardownThrows > ok()"), run.results());
        assertTrue(run.result("Teardown failed").getAsJsonObject("error").get("stack")
                .getAsString().contains("server did not stop"));
        assertEquals("failed", run.verdict());
    }

    @Test
    @DisplayName("several classes failing at once are told apart, in parallel too")
    void severalAtOnce() {
        Class<?>[] classes = {
                ContainerFixtures.Fine.class,
                ContainerFixtures.BeforeAllThrows.class,
                ContainerFixtures.AfterAllThrows.class,
                ContainerFixtures.NestedSetupThrows.class,
                ContainerFixtures.ArgumentsThrow.class,
        };
        List<String> expected = List.of(
                "failed: AfterAllThrows > Class teardown failed",
                "failed: ArgumentsThrow > adds(int)",
                "failed: BeforeAllThrows > Class setup failed",
                "failed: Inner > Class setup failed",
                "passed: AfterAllThrows > ok()",
                "passed: ArgumentsThrow > ok()",
                "passed: Fine > ok()",
                "passed: NestedSetupThrows > outerOk()");

        RecordedRun sequential = RecordedRun.of(classes);
        assertEquals(expected, sequential.results());
        assertEquals("failed", sequential.verdict());

        RecordedRun parallel = RecordedRun.with(RecordedRun.PARALLEL, classes);
        assertEquals(expected, parallel.results());
        assertEquals("failed", parallel.verdict());
    }

    @Test
    @DisplayName("neither a disabled reporter nor a refusing server changes what JUnit decided")
    void theOutcomeIsJUnits() {
        Class<?>[] classes = {
                ContainerFixtures.BeforeAllThrows.class,
                ContainerFixtures.AfterAllThrows.class,
        };

        RecordedRun disabled = RecordedRun.disabled(classes);
        assertEquals(List.of(), disabled.paths());
        assertEquals(2, disabled.summary().getTotalFailureCount());
        assertEquals(1, disabled.summary().getTestsSucceededCount());

        RecordedRun refused = RecordedRun.refused(classes);
        assertEquals(2, refused.summary().getTotalFailureCount());
        assertEquals(1, refused.summary().getTestsSucceededCount());
    }
}
