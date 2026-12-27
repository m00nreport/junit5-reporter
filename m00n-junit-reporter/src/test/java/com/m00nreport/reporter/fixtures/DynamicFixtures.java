package com.m00nreport.reporter.fixtures;

import com.m00nreport.reporter.M00NStep;
import com.m00nreport.reporter.StepProxy;
import com.m00nreport.reporter.annotations.Step;
import com.m00nreport.reporter.annotations.TestCaseId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.net.URI;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.DynamicContainer.dynamicContainer;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/** Test factories, green and red. Run by DynamicTestReportingTest, never by the build. */
public final class DynamicFixtures {

    private DynamicFixtures() {
    }

    public static class AllPass {
        @TestFactory
        Stream<DynamicTest> many() {
            return IntStream.range(0, 3).mapToObj(i -> dynamicTest("case " + i, () -> { }));
        }
    }

    public static class ManyPass {
        @TestFactory
        Stream<DynamicTest> many() {
            return IntStream.range(0, 200).mapToObj(i -> dynamicTest("case " + i, () -> { }));
        }

        @Test
        void ordinary() {
        }
    }

    public static class OneFails {
        @TestFactory
        Stream<DynamicTest> many() {
            return IntStream.range(0, 3).mapToObj(i ->
                    dynamicTest("case " + i, () -> assertNotEquals(1, i, "one is wrong")));
        }

        @Test
        void ok() {
        }
    }

    public static class Containers {
        @TestFactory
        Stream<DynamicNode> tree() {
            return Stream.of(
                    dynamicContainer("numbers", List.of(
                            dynamicContainer("even", List.of(dynamicTest("two", () -> { }))),
                            dynamicTest("one", () -> { }))),
                    dynamicTest("alone", () -> { }));
        }
    }

    public static class FactoryThrows {
        @TestFactory
        Stream<DynamicTest> many() {
            throw new IllegalStateException("no cases");
        }
    }

    public static class FactoryThrowsHalfway {
        @TestFactory
        Stream<DynamicTest> many() {
            return IntStream.range(0, 3).mapToObj(i -> {
                if (i == 2) {
                    throw new IllegalStateException("no third case");
                }
                return dynamicTest("case " + i, () -> { });
            });
        }
    }

    /** The second container says it comes from a class, which does not make it one. */
    public static class ContainersThrow {
        @TestFactory
        Stream<DynamicNode> tree() {
            return Stream.of(
                    dynamicContainer("broken", Stream.generate(() -> {
                        throw new IllegalStateException("no children");
                    })),
                    dynamicContainer("broken too", URI.create("class:java.lang.String"),
                            Stream.generate(() -> {
                                throw new IllegalStateException("no children either");
                            })));
        }
    }

    public static class SetupThrows {
        @BeforeEach
        void early() {
            throw new IllegalStateException("early");
        }

        @TestFactory
        Stream<DynamicTest> many() {
            return Stream.of(dynamicTest("never runs", () -> { }));
        }
    }

    public static class TeardownThrows {
        @TestFactory
        Stream<DynamicTest> many() {
            return Stream.of(dynamicTest("case", () -> { }));
        }

        @AfterEach
        void late() {
            throw new IllegalStateException("late");
        }
    }

    public static class GivesUp {
        @TestFactory
        Stream<DynamicTest> many() {
            return Stream.of(
                    dynamicTest("assumes", () -> Assumptions.assumeTrue(false, "no network")),
                    dynamicTest("aborts", () -> Assumptions.abort("no network")),
                    dynamicTest("runs", () -> { }));
        }
    }

    public static class NoCases {
        @TestFactory
        Stream<DynamicTest> many() {
            return Stream.empty();
        }
    }

    /** "Attempt" in the name of a dynamic test is a word, not a retry. */
    public static class SameNames {
        @TestFactory
        Stream<DynamicTest> many() {
            return Stream.of(
                    dynamicTest("Attempt 2", () -> { }),
                    dynamicTest("Attempt 2", () -> {
                        throw new AssertionError("the second one");
                    }));
        }
    }

    @DisplayName("Price list")
    public static class Named {
        @TestFactory
        @DisplayName("every price")
        @TestCaseId("31")
        Stream<DynamicTest> many() {
            return Stream.of(dynamicTest("is positive", () -> { }));
        }

        @TestFactory
        @DisplayName("every broken price")
        @TestCaseId("32")
        Stream<DynamicTest> broken() {
            throw new IllegalStateException("no prices");
        }
    }

    public interface Cart {
        @Step("pay")
        void pay();
    }

    public static class WithSteps {
        @TestFactory
        Stream<DynamicTest> many() {
            Cart cart = StepProxy.create(Cart.class, () -> { });
            return IntStream.range(0, 8).mapToObj(i -> dynamicTest("case " + i, () -> {
                add("item " + i);
                Thread.sleep(5);
                cart.pay();
            }));
        }

        @Test
        void ordinary() {
            add("ordinary item");
        }

        private static void add(String item) {
            M00NStep.current().ifPresent(test ->
                    test.completeStep(test.addStep("add " + item, "step"), true, null));
        }
    }
}
