package com.m00nreport.reporter;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JUnit Platform Listener for run-level lifecycle.
 * 
 * <p>Registered via ServiceLoader (META-INF/services).</p>
 * 
 * <p>Responsibilities:</p>
 * <ul>
 *   <li>testPlanExecutionStarted: Start the M00N run with total test count</li>
 *   <li>executionFinished: Report a failure that belongs to no test, such as @BeforeAll, and
 *       complete the dynamic tests</li>
 *   <li>testPlanExecutionFinished: End the M00N run with final status</li>
 * </ul>
 * 
 * <p>The final status is JUnit's own verdict: failed when it finished anything as FAILED. A retry
 * extension ends an attempt it will repeat as ABORTED, so only the last attempt counts. Tests run
 * in parallel, so callbacks can arrive on any thread.</p>
 */
public class M00NTestExecutionListener implements TestExecutionListener {
    
    private static final Logger log = LoggerFactory.getLogger(M00NTestExecutionListener.class);
    
    /** The plan being executed, or null while there is nothing to report or the run is not ours. */
    private volatile TestPlan plan;
    
    /** True once JUnit finished a test or a container as FAILED. */
    private volatile boolean anythingFailed;
    
    /** Containers whose children were reached: what fails in them after that is teardown. */
    private final Set<String> reachedChildren = ConcurrentHashMap.newKeySet();
    
    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        try {
            plan = null;
            anythingFailed = false;
            reachedChildren.clear();
            
            M00NReporter reporter = M00NReporter.getInstance();
            if (!reporter.isEnabled() || !reporter.claimRun(this)) return;
            plan = testPlan;
            
            // Count test identifiers - includes both regular tests and test templates
            // isTest() returns false for @RetryingTest/@ParameterizedTest which are containers
            int regularTests = (int) testPlan.countTestIdentifiers(TestIdentifier::isTest);
            
            // Also count test templates (containers with children) - like @RetryingTest, @ParameterizedTest
            int templateTests = (int) testPlan.countTestIdentifiers(id -> 
                id.isContainer() && id.getSource().isPresent() && 
                id.getSource().get().toString().contains("Method"));
            
            int totalTests = regularTests + templateTests;
            log.info("[M00NReporter] Test count: {} regular + {} templates = {}", 
                regularTests, templateTests, totalTests);
            
            // Always start the run if we have any tests, or even if count is uncertain
            // The actual count will be tracked as tests are started
            reporter.startRun(Math.max(totalTests, 1));
            log.info("[M00NReporter] Started run");
        } catch (Exception e) {
            log.warn("[M00NReporter] Failed to start run: {}", e.getMessage());
        }
    }
    
    @Override
    public void executionStarted(TestIdentifier identifier) {
        markParentReached(identifier);
    }
    
    @Override
    public void executionSkipped(TestIdentifier identifier, String reason) {
        markParentReached(identifier);
    }
    
    private void markParentReached(TestIdentifier identifier) {
        if (plan != null) {
            identifier.getParentId().ifPresent(reachedChildren::add);
        }
    }
    
    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        if (identifier.isTest() && isDynamic(identifier)) {
            completeDynamicTest(identifier, result);
        }
        
        TestPlan current = plan;
        if (current == null || result.getStatus() != TestExecutionResult.Status.FAILED) return;
        
        anythingFailed = true;
        // A failed test is reported by M00NExtension. A failed container has nobody else.
        if (identifier.isTest()) return;
        try {
            reportContainer(current, identifier, result.getThrowable().orElse(null));
        } catch (Exception e) {
            log.warn("[M00NReporter] Failed to report '{}': {}", identifier.getDisplayName(), e.getMessage());
        }
    }
    
    /**
     * Completes the result that M00NExtension opened for a dynamic test. Whoever owns the run: a
     * result that was opened has to be closed.
     */
    private static void completeDynamicTest(TestIdentifier identifier, TestExecutionResult result) {
        try {
            M00NReporter reporter = M00NReporter.getInstance();
            String key = identifier.getUniqueId();
            if (reporter.getActiveTest(key) == null) return; // A class the extension does not watch
            
            String status = switch (result.getStatus()) {
                case SUCCESSFUL -> "passed";
                case ABORTED -> "skipped";
                case FAILED -> "failed";
            };
            reporter.completeTest(status, result.getThrowable().orElse(null), key);
        } catch (Exception e) {
            log.warn("[M00NReporter] Failed to complete '{}': {}", identifier.getDisplayName(), e.getMessage());
        }
    }
    
    /**
     * Reports a failed container as one failed result: a method or a dynamic container under its
     * own name, a class under a fixed phrase beside its tests. The phrases must not change,
     * because history is grouped by title.
     */
    private void reportContainer(TestPlan current, TestIdentifier container, Throwable error) {
        LinkedList<String> titles = new LinkedList<>();
        TestIdentifier owner = container;
        while (owner != null && !isClass(owner)) {
            titles.addFirst(titleOf(owner));
            owner = current.getParent(owner).orElse(null);
        }
        
        String phase = reachedChildren.contains(container.getUniqueId()) ? "teardown" : "setup";
        String suite;
        String className = null;
        List<String> path = titles;
        if (owner == null) {
            // The engine itself, or a container of an engine that knows no classes
            suite = container.getDisplayName();
            path = List.of(phase.equals("setup") ? "Setup failed" : "Teardown failed");
        } else {
            suite = suiteOf(owner);
            className = ((ClassSource) owner.getSource().orElseThrow()).getClassName();
            if (titles.isEmpty()) {
                path = List.of("Class " + phase + " failed");
            }
        }
        
        M00NReporter reporter = M00NReporter.getInstance();
        String key = container.getUniqueId();
        if (reporter.startTest(suite, path, className, 0, key) != null) {
            reporter.completeTest("failed", error, key);
        }
    }
    
    /** A dynamic container can name a class as its source and is still no class. */
    private static boolean isClass(TestIdentifier identifier) {
        return identifier.getSource().orElse(null) instanceof ClassSource && !isDynamic(identifier);
    }
    
    private static boolean isDynamic(TestIdentifier identifier) {
        return identifier.getUniqueIdObject().getLastSegment().getType().startsWith("dynamic-");
    }
    
    private static String suiteOf(TestIdentifier owner) {
        try {
            return M00NExtension.suiteTitle(((ClassSource) owner.getSource().orElseThrow()).getJavaClass());
        } catch (Exception e) {
            return owner.getDisplayName(); // The class cannot be loaded from here
        }
    }
    
    private static String titleOf(TestIdentifier identifier) {
        TestSource source = identifier.getSource().orElse(null);
        if (source instanceof MethodSource method && !isDynamic(identifier)) {
            try {
                return M00NExtension.containerTitle(
                    method.getJavaClass(), method.getJavaMethod(), identifier.getDisplayName());
            } catch (Exception e) {
                // The method cannot be loaded from here; its name is still known
            }
        }
        return identifier.getDisplayName();
    }
    
    @Override
    public void testPlanExecutionFinished(TestPlan testPlan) {
        try {
            if (plan == null) return;
            plan = null;
            
            M00NReporter reporter = M00NReporter.getInstance();
            reporter.releaseRun(this);
            
            String status;
            if (anythingFailed) {
                status = "failed";
            } else if (reporter.getTestsPassed() > 0) {
                status = "passed";
            } else {
                status = "finished";
            }
            
            reporter.endRun(status);
        } catch (Exception e) {
            log.warn("[M00NReporter] Failed to end run: {}", e.getMessage());
        }
    }
}
