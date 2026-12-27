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
 *   <li>executionFinished: Complete the dynamic tests, and report every failure that nobody else
 *       reports, such as @BeforeAll</li>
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
    
    /** The ids of the tests and containers that JUnit has started and not finished. */
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    
    /** Containers whose children were reached: what fails in them after that is teardown. */
    private final Set<String> reachedChildren = ConcurrentHashMap.newKeySet();
    
    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        try {
            plan = null;
            anythingFailed = false;
            running.clear();
            reachedChildren.clear();
            
            M00NReporter reporter = M00NReporter.getInstance();
            if (!reporter.isEnabled() || !reporter.claimRun(running)) return;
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
        if (plan != null) {
            running.add(identifier.getUniqueId());
        }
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
        TestPlan current = plan;
        if (current == null) return;
        
        boolean failed = result.getStatus() == TestExecutionResult.Status.FAILED;
        if (failed) {
            anythingFailed = true;
        }
        try {
            Throwable error = result.getThrowable().orElse(null);
            if (identifier.isTest()) {
                finishTest(current, identifier, result.getStatus(), error);
            } else if (failed) {
                reportContainer(current, identifier, error);
            }
        } catch (Exception e) {
            log.warn("[M00NReporter] Failed to report '{}': {}", identifier.getDisplayName(), e.getMessage());
        } finally {
            running.remove(identifier.getUniqueId());
        }
    }
    
    /**
     * M00NExtension has reported an ordinary test by now. It only opens a dynamic one, because JUnit
     * tells no extension how that ended. And it never hears of a test that failed while JUnit
     * prepared it, or in a class or an engine without the extension: a failure is reported from
     * here, so that a red launch has a reason in it.
     */
    private static void finishTest(TestPlan current, TestIdentifier test, TestExecutionResult.Status status,
                                   Throwable error) {
        M00NReporter reporter = M00NReporter.getInstance();
        String key = test.getUniqueId();
        if (!reporter.wasStarted(key) && status == TestExecutionResult.Status.FAILED) {
            startMissedTest(current, test);
        }
        if (reporter.getActiveTest(key) != null) {
            reporter.completeTestInBackground(switch (status) {
                case SUCCESSFUL -> "passed";
                case ABORTED -> "skipped";
                case FAILED -> "failed";
            }, error, key);
        }
    }
    
    /** Opens a result for a test that the extension never saw, with the title it would have had. */
    private static void startMissedTest(TestPlan current, TestIdentifier test) {
        if (test.getSource().orElse(null) instanceof MethodSource method && !isDynamic(test)) {
            try {
                M00NExtension.startTest(new M00NExtension.TestNode(
                    method.getJavaClass(), method.getJavaMethod(), test.getUniqueId(), test.getDisplayName()));
                return;
            } catch (Exception e) {
                // The method cannot be loaded from here; the names in the plan are still known
            }
        }
        startWhereItStands(current, test, test.getDisplayName(), null);
    }
    
    /**
     * Reports a failed container as one failed result: a method or a dynamic container under its
     * own name, a class under a fixed phrase beside its tests. The phrases must not change,
     * because history is grouped by title.
     */
    private void reportContainer(TestPlan current, TestIdentifier container, Throwable error) {
        boolean teardown = reachedChildren.contains(container.getUniqueId());
        if (startWhereItStands(current, container,
                teardown ? "Class teardown failed" : "Class setup failed",
                teardown ? "Teardown failed" : "Setup failed")) {
            M00NReporter.getInstance().completeTest("failed", error, container.getUniqueId());
        }
    }
    
    /**
     * Opens a result below the class that an identifier belongs to.
     *
     * @param ofClass the title when it is the class itself
     * @param ofEngine the title of a container that has no class: the engine, or one of its files
     */
    private static boolean startWhereItStands(TestPlan current, TestIdentifier identifier,
                                              String ofClass, String ofEngine) {
        LinkedList<String> titles = new LinkedList<>();
        TestIdentifier owner = identifier;
        while (owner != null && !isClass(owner)) {
            titles.addFirst(titleOf(owner));
            owner = current.getParent(owner).orElse(null);
        }
        
        String suite;
        String className = null;
        if (owner != null) {
            suite = suiteOf(owner);
            className = ((ClassSource) owner.getSource().orElseThrow()).getClassName();
            if (titles.isEmpty()) {
                titles.add(ofClass);
            }
        } else if (identifier.isTest()) {
            suite = titles.removeFirst(); // The engine
        } else {
            suite = identifier.getDisplayName();
            titles = new LinkedList<>(List.of(ofEngine));
        }
        return M00NReporter.getInstance()
            .startTest(suite, titles, className, 0, identifier.getUniqueId()) != null;
    }
    
    /** A dynamic container can name a class as its source and is still no class. */
    private static boolean isClass(TestIdentifier identifier) {
        return identifier.isContainer() && !isDynamic(identifier)
            && identifier.getSource().orElse(null) instanceof ClassSource;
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
            reporter.releaseRun(running);
            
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
