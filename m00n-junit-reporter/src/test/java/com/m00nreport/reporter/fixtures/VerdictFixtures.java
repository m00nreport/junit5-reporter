package com.m00nreport.reporter.fixtures;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junitpioneer.jupiter.RetryingTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
