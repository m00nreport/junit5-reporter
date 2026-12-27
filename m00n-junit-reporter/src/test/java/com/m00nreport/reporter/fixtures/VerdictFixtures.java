package com.m00nreport.reporter.fixtures;

import com.m00nreport.reporter.M00NExtension;
import com.m00nreport.reporter.M00NTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.DynamicTestInvocationContext;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junitpioneer.jupiter.ExpectedToFail;
import org.junitpioneer.jupiter.RetryingTest;
import org.opentest4j.TestAbortedException;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/** Suites whose final word is easy to get wrong. Run by RunVerdictTest, never by the build. */
public final class VerdictFixtures {

    private VerdictFixtures() {
    }

    public static class Flaky {
        /** Fails on its first attempt in every launch. */
        public static int attempts;

        @RetryingTest(3)
        void flaky() {
            if (attempts++ == 0) {
                throw new IllegalStateException("first attempt");
            }
        }
    }

    public static class FlakyWithBadTeardown {
        private static int attempts;

        @RetryingTest(3)
        void flaky() {
            if (attempts++ == 0) {
                throw new IllegalStateException("first attempt");
            }
        }

        @AfterAll
        static void late() {
            attempts = 0;
            throw new IllegalStateException("late");
        }
    }

    public static class NeverRecovers {
        @RetryingTest(2)
        void broken() {
            throw new IllegalStateException("every attempt");
        }
    }

    /** Every attempt fails, and after the first one the teardown fails as well. */
    public static class RetryWithBadTeardown {
        private static int attempts;

        @RetryingTest(2)
        void broken() {
            throw new IllegalStateException("the body");
        }

        @AfterEach
        void late() {
            if (attempts++ % 2 == 0) {
                throw new IllegalStateException("the teardown");
            }
        }
    }

    public static class FailsThenPasses {
        @ParameterizedTest(name = "adds")
        @ValueSource(ints = {1, 2})
        void adds(int number) {
            assertEquals(2, number);
        }
    }

    public static class PassesThenFails {
        @ParameterizedTest(name = "adds")
        @ValueSource(ints = {2, 1})
        void adds(int number) {
            assertEquals(2, number);
        }
    }

    public static class OneRepetitionFails {
        @RepeatedTest(value = 3, name = "again")
        void again(RepetitionInfo repetition) {
            assertEquals(false, repetition.getCurrentRepetition() == 2);
        }
    }

    /** Three ways of giving up on a test, all of them green for JUnit. */
    public static class GivesUp {
        @Test
        void assumes() {
            Assumptions.assumeTrue(false, "no network");
        }

        @Test
        void aborts() {
            Assumptions.abort("no database");
        }

        @Test
        void abortsWithACause() {
            throw new TestAbortedException("no license", new IllegalStateException("expired"));
        }
    }

    public static class SetupGivesUp {
        @BeforeEach
        void early() {
            throw new TestAbortedException("no license", new IllegalStateException("expired"));
        }

        @RetryingTest(2)
        void neverRuns() {
        }
    }

    public static class KnownBug {
        @Test
        @ExpectedToFail("ticket 42 is open")
        void broken() {
            throw new IllegalStateException("still broken");
        }

        /** The bug is gone, and JUnit Pioneer fails the test for it. */
        @Test
        @ExpectedToFail("ticket 43 is open")
        void fixed() {
        }
    }

    @ExtendWith(Forgives.class)
    public static class Forgiven {
        @Test
        void forgiven() {
            throw new IllegalStateException("forgive me");
        }

        @Test
        void abandoned() {
            throw new IllegalStateException("abandon me");
        }

        @Test
        void broken() {
            throw new IllegalStateException("broken");
        }
    }

    public static class Forgives implements TestExecutionExceptionHandler {
        @Override
        public void handleTestExecutionException(ExtensionContext context, Throwable thrown) throws Throwable {
            if ("abandon me".equals(thrown.getMessage())) {
                throw new TestAbortedException("abandoned by an extension", thrown);
            }
            if (!"forgive me".equals(thrown.getMessage())) {
                throw thrown;
            }
        }
    }

    /** The body returns, and an extension fails the test after it. */
    @ExtendWith(FailsAfterwards.class)
    public static class FailedAfterwards {
        @Test
        void bodyPasses() {
        }
    }

    public static class FailsAfterwards implements AfterEachCallback {
        @Override
        public void afterEach(ExtensionContext context) {
            throw new IllegalStateException("leaked a connection");
        }
    }

    public static class RetryGivesUp {
        private static int attempts;

        @RetryingTest(3)
        void flaky() {
            if (attempts++ % 2 == 0) {
                throw new IllegalStateException("first attempt");
            }
            Assumptions.abort("no database any more");
        }
    }

    /** The other extension stands around ours and has the last word on every dynamic test. */
    @ExtendWith({Overrules.class, M00NExtension.class})
    public static class Overruled {
        @TestFactory
        Stream<DynamicTest> many() {
            return Stream.of(
                    dynamicTest("forgiven", () -> {
                        throw new IllegalStateException("forgive me");
                    }),
                    dynamicTest("condemned", () -> { }));
        }
    }

    public static class Overrules implements InvocationInterceptor {
        @Override
        public void interceptDynamicTest(Invocation<Void> invocation, DynamicTestInvocationContext test,
                                         ExtensionContext context) throws Throwable {
            try {
                invocation.proceed();
            } catch (IllegalStateException forgiven) {
                return;
            }
            throw new IllegalStateException("condemned by an extension");
        }
    }

    /** Auto-detected and annotated at once. */
    @M00NTest
    public static class RegisteredTwice {
        @Test
        void ok() {
        }

        @Test
        void broken() {
            throw new IllegalStateException("broken");
        }
    }

    public static class OnlyDisabled {
        @Test
        @Disabled("not today")
        void off() {
        }
    }

    public static class Fails {
        @Test
        void broken() {
            throw new IllegalStateException("broken");
        }
    }

    /** The way extensions are tested: a launcher inside a test, over a class that has to fail. */
    @TestMethodOrder(MethodOrderer.MethodName.class)
    public static class UsesALauncher {
        @Test
        void a_startsIt() {
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                    .selectors(DiscoverySelectors.selectClass(ContainerFixtures.BeforeAllThrows.class))
                    .build());
        }

        @Test
        void b_comesAfter() {
        }
    }

    /** The second test fails in the constructor, before any callback of an extension. */
    @TestMethodOrder(MethodOrderer.MethodName.class)
    public static class ConstructorThrows {
        private static int instances;

        public ConstructorThrows() {
            if (++instances % 2 == 0) {
                throw new IllegalStateException("no instance");
            }
        }

        @Test
        void a_fails() {
            throw new IllegalStateException("broken");
        }

        @Test
        void b_neverRuns() {
        }
    }
}
