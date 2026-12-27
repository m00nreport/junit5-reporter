package com.m00nreport.reporter.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** A step added by hand and never completed must not run forever on the page of the launch. */
class TestResultStepsTest {

    private static TestResult started() {
        TestResult test = new TestResult();
        test.start("run", "Suite", "test", "com.example.Suite");
        return test;
    }

    @ParameterizedTest(name = "a {0} test leaves its open step {1}")
    @CsvSource({"passed,passed", "failed,failed", "skipped,passed"})
    void anOpenStepEndsWithItsTest(String test, String step) {
        TestResult result = started();
        StepData open = result.addStep("open", "step");

        result.end(test, null);

        assertEquals(step, open.getStatus());
        assertNotNull(open.getDuration());
    }

    @Test
    void aCompletedStepKeepsItsOwnResult() {
        TestResult result = started();
        result.completeStep(result.addStep("broke", "step"), false, null);
        result.completeStep(result.addStep("held", "step"), true, null);
        result.addStep("open", "step");

        result.end("passed", null);

        assertEquals("failed,passed,passed",
                result.getSteps().stream().map(StepData::getStatus).collect(Collectors.joining(",")));
    }
}
