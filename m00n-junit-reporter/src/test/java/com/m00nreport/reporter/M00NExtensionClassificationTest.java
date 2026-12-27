package com.m00nreport.reporter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Whether a test that JUnit calls ABORTED was skipped or failed.
 *
 * It gave up, so it was skipped, whatever it said and whatever caused it. The one exception is an
 * attempt that a retry extension will repeat: its body failed, and only the extension calls it
 * aborted. What the body threw is what separates the two.
 *
 * The outcome of real tests, JUnit Pioneer's included, is checked in RunVerdictTest.
 */
class M00NExtensionClassificationTest {

    @Test
    @DisplayName("an abandoned assumption is a skip")
    void abandonedAssumptionIsSkipped() {
        // The exact shape Assumptions.assumeTrue(false, "reason") produces.
        var aborted = new TestAbortedException("Assumption failed: canonical skip");

        assertEquals("skipped", M00NExtension.statusOfAborted(false, aborted));
    }

    @Test
    @DisplayName("an assumption with no message is still a skip")
    void bareAssumptionIsSkipped() {
        assertEquals("skipped", M00NExtension.statusOfAborted(false, new TestAbortedException()));
    }

    @Test
    @DisplayName("a failure that another extension turned into an abort is a skip")
    void wrappedFailureIsSkipped() {
        // @ExpectedToFail does this, and the build stays green.
        assertEquals("skipped",
            M00NExtension.statusOfAborted(false, new AssertionError("expected 2 but was 3")));
        assertEquals("skipped", M00NExtension.statusOfAborted(false,
            new TestAbortedException("known bug", new AssertionError("expected 2 but was 3"))));
    }

    @Test
    @DisplayName("an abort in words of its own is a skip")
    void unrelatedMessageIsSkipped() {
        // Assumptions.abort("no network") says nothing about an assumption.
        assertEquals("skipped",
            M00NExtension.statusOfAborted(false, new TestAbortedException("no network")));
    }

    @Test
    @DisplayName("an attempt that failed and will be repeated is a failure")
    void repeatedAttemptIsFailed() {
        assertEquals("failed", M00NExtension.statusOfAborted(true, new AssertionError("nope")));
        assertEquals("failed", M00NExtension.statusOfAborted(true,
            new IllegalStateException("canonical thrown error")));
    }

    @Test
    @DisplayName("an attempt that gave up is a skip, because nothing repeats it")
    void attemptThatGaveUpIsSkipped() {
        assertEquals("skipped",
            M00NExtension.statusOfAborted(true, new TestAbortedException("no network")));
    }

    @Test
    @DisplayName("a body that never ran failed nothing")
    void nothingThrownIsSkipped() {
        // @BeforeEach gave up. Defaulting to "failed" there would invent a failure out of an
        // absence, which is the worse of the two ways to be wrong.
        assertEquals("skipped", M00NExtension.statusOfAborted(true, null));
        assertEquals("skipped", M00NExtension.statusOfAborted(false, null));
    }

    // --- a display name that is only an invocation index -------------------------
    //
    // The display-name resolver prefers an invocation's name over the method's @DisplayName -
    // right for @ParameterizedTest, where the invocation name carries the arguments, and wrong
    // for JUnit Pioneer's @RetryingTest, which names its invocations "[1]" and "[2]".

    @Test
    @DisplayName("an index alone is not a name")
    void bareIndexIsRecognised() {
        assertEquals(true, M00NExtension.isBareInvocationIndex("[1]"));
        assertEquals(true, M00NExtension.isBareInvocationIndex("[2]"));
        assertEquals(true, M00NExtension.isBareInvocationIndex("[10]"));
        assertEquals(true, M00NExtension.isBareInvocationIndex("  [3]  "));
    }

    @Test
    @DisplayName("a parameterized invocation name is left alone")
    void parameterisedNamesAreKept() {
        // These carry the arguments, which is the whole reason the resolver prefers them.
        assertEquals(false, M00NExtension.isBareInvocationIndex("[chromium]"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("[1] firefox"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("1: login with admin"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("[TC-1]"));
    }

    @Test
    @DisplayName("nothing that is not a bracketed number counts")
    void hostileInput() {
        assertEquals(false, M00NExtension.isBareInvocationIndex(null));
        assertEquals(false, M00NExtension.isBareInvocationIndex(""));
        assertEquals(false, M00NExtension.isBareInvocationIndex("[]"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("[ ]"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("1"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("[1"));
        assertEquals(false, M00NExtension.isBareInvocationIndex("1]"));
    }

    // --- which annotations mean a retry ------------------------------------------
    //
    // Matched by simple name so the reporter takes no compile dependency on JUnit Pioneer, which
    // is optional for consumers. The list is small and worth pinning: widening it would make every
    // @ParameterizedTest invocation index look like a retry attempt.

    @Test
    @DisplayName("the retrying annotations are recognised by name")
    void retryingAnnotationsRecognised() {
        assertEquals(true, M00NExtension.isRetryingAnnotationName("RetryingTest"));
        assertEquals(true, M00NExtension.isRetryingAnnotationName("Retry"));
    }

    @Test
    @DisplayName("nothing else counts, least of all a parameterized test")
    void otherAnnotationsAreNotRetries() {
        assertEquals(false, M00NExtension.isRetryingAnnotationName("ParameterizedTest"));
        assertEquals(false, M00NExtension.isRetryingAnnotationName("RepeatedTest"));
        assertEquals(false, M00NExtension.isRetryingAnnotationName("Test"));
        assertEquals(false, M00NExtension.isRetryingAnnotationName("retryingtest"));
        assertEquals(false, M00NExtension.isRetryingAnnotationName(""));
        assertEquals(false, M00NExtension.isRetryingAnnotationName(null));
    }
}
