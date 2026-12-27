package com.m00nreport.reporter.fixtures;

import com.m00nreport.reporter.annotations.TestCaseId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Classes that fail outside their tests. Run by ContainerFailureTest, never by the build. */
public final class ContainerFixtures {

    private ContainerFixtures() {
    }

    public static class Fine {
        @Test
        void ok() {
        }
    }

    public static class BeforeAllThrows {
        @BeforeAll
        static void early() {
            throw new IllegalStateException("early");
        }

        @Test
        void neverRuns() {
        }

        @Test
        void neverRunsEither() {
        }
    }

    public static class AfterAllThrows {
        @Test
        void ok() {
        }

        @AfterAll
        static void late() {
            throw new IllegalStateException("late");
        }
    }

    public static class BothThrow {
        @BeforeAll
        static void early() {
            throw new IllegalStateException("early");
        }

        @Test
        void neverRuns() {
        }

        @AfterAll
        static void late() {
            throw new IllegalStateException("late");
        }
    }

    /** A disabled test is skipped after the setup, so the class did get past it. */
    public static class AfterAllThrowsBehindDisabled {
        @Test
        @Disabled("not today")
        void off() {
        }

        @AfterAll
        static void late() {
            throw new IllegalStateException("late");
        }
    }

    @DisplayName("Checkout page")
    @TestCaseId("7")
    public static class Named {
        @Test
        void ok() {
        }

        @AfterAll
        static void late() {
            throw new IllegalStateException("late");
        }
    }

    public static class NoMessage {
        @BeforeAll
        static void early() {
            throw new IllegalStateException();
        }

        @Test
        void neverRuns() {
        }
    }

    /** An abandoned assumption skips the class; the build stays green. */
    public static class BeforeAllAborts {
        @BeforeAll
        static void early() {
            Assumptions.assumeTrue(false, "no database here");
        }

        @Test
        void neverRuns() {
        }
    }

    public static class NestedSetupThrows {
        @Test
        void outerOk() {
        }

        @Nested
        class Inner {
            @BeforeAll
            static void early() {
                throw new IllegalStateException("inner early");
            }

            @Test
            void neverRuns() {
            }
        }
    }

    public static class OuterSetupThrows {
        @BeforeAll
        static void early() {
            throw new IllegalStateException("outer early");
        }

        @Nested
        class Inner {
            @Test
            void neverRuns() {
            }
        }
    }

    /** The outer class has no test of its own, only the nested class below it. */
    public static class OuterTeardownThrows {
        @Nested
        class Inner {
            @Test
            void innerOk() {
            }
        }

        @AfterAll
        static void late() {
            throw new IllegalStateException("outer late");
        }
    }

    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    public static class PerClassConstructorThrows {
        public PerClassConstructorThrows() {
            throw new IllegalStateException("no instance");
        }

        @Test
        void neverRuns() {
        }
    }

    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    public static class PerClassSetupThrows {
        @BeforeAll
        void early() {
            throw new IllegalStateException("early");
        }

        @Test
        void neverRuns() {
        }
    }

    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    public static class PerClassTeardownThrows {
        @Test
        void ok() {
        }

        @AfterAll
        void late() {
            throw new IllegalStateException("late");
        }
    }

    public static class ArgumentsThrow {
        @ParameterizedTest
        @MethodSource("numbers")
        void adds(int number) {
        }

        @Test
        void ok() {
        }

        static Stream<Integer> numbers() {
            throw new IllegalStateException("no numbers");
        }
    }

    public static class ArgumentsThrowHalfway {
        @ParameterizedTest(name = "adds {0}")
        @MethodSource("numbers")
        void adds(int number) {
        }

        static Stream<Integer> numbers() {
            return IntStream.rangeClosed(1, 3).mapToObj(number -> {
                if (number == 3) {
                    throw new IllegalStateException("no third number");
                }
                return number;
            });
        }
    }

    public static class NoArguments {
        @ParameterizedTest
        @DisplayName("adds two numbers")
        @TestCaseId("12")
        @MethodSource("numbers")
        void adds(int number) {
        }

        static Stream<Integer> numbers() {
            return Stream.empty();
        }
    }

    /** One case per invocation, and no invocation to pick one for. */
    public static class CasePerInvocation {
        @ParameterizedTest
        @TestCaseId(parametrized = true, value = "21, 22")
        @MethodSource("numbers")
        void adds(int number) {
        }

        static Stream<Integer> numbers() {
            throw new IllegalStateException("no numbers");
        }
    }

    /** The usual shape of a global hook: closed by JUnit after the last class. */
    @ExtendWith(ClosesBadly.class)
    public static class GlobalTeardownThrows {
        @Test
        void ok() {
        }
    }

    public static class ClosesBadly implements BeforeAllCallback {
        @Override
        public void beforeAll(ExtensionContext context) {
            context.getRoot().getStore(ExtensionContext.Namespace.GLOBAL).put("server",
                    (ExtensionContext.Store.CloseableResource) () -> {
                        throw new IllegalStateException("server did not stop");
                    });
        }
    }
}
