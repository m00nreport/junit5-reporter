package com.m00nreport.reporter;

import com.m00nreport.reporter.annotations.TestCaseId;
import com.m00nreport.reporter.model.TestResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.extension.*;
import org.junit.platform.commons.support.AnnotationSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JUnit 5 Extension for M00N Report integration.
 * 
 * <p>This extension is automatically registered via ServiceLoader.
 * No annotation needed on test classes.</p>
 * 
 * <p>Features:</p>
 * <ul>
 *   <li>Automatic test lifecycle tracking</li>
 *   <li>Retry detection (for @RetryingTest)</li>
 *   <li>Thread-safe parallel execution</li>
 *   <li>Catches intermediate retry failures via InvocationInterceptor</li>
 *   <li>Reports every dynamic test of a @TestFactory; the factory itself is no test</li>
 * </ul>
 */
public class M00NExtension implements 
        BeforeEachCallback,
        AfterEachCallback,
        TestWatcher,
        InvocationInterceptor {
    
    private static final Logger log = LoggerFactory.getLogger(M00NExtension.class);
    
    private static final ExtensionContext.Namespace NAMESPACE = 
        ExtensionContext.Namespace.create(M00NExtension.class);
    private static final String TEST_RESULT_KEY = "testResult";
    
    // Pattern to detect retry attempt from display name
    // ONLY matches JUnit Pioneer's @RetryingTest patterns:
    // - "Attempt 1", "Attempt 2" (explicit attempt indicator)
    // - "Test name - Attempt 3" (test name with attempt suffix)
    // NOTE: Does NOT match "[1]", "[2]" or "#1" - these are parameterized test invocations, NOT retries!
    private static final Pattern RETRY_PATTERN = Pattern.compile(
        "\\bAttempt\\s+(\\d+)",
        Pattern.CASE_INSENSITIVE
    );

    // Extracts the 1-based invocation index from a test template unique ID,
    // e.g. ".../[test-template-invocation:#3]" -> 3
    private static final Pattern INVOCATION_INDEX_PATTERN = Pattern.compile(
        "test-template-invocation:#(\\d+)"
    );
    
    // =========================================================================
    // Test Lifecycle
    // =========================================================================
    
    @Override
    public void beforeEach(ExtensionContext context) {
        try {
            // A factory is no test and gets no TestWatcher callback, so a result opened here would
            // never be completed. Its dynamic tests are reported by interceptDynamicTest.
            if (!M00NReporter.getInstance().isEnabled() || isTestFactory(context)) return;
            
            TestResult result = startTest(context);
            if (result != null) {
                // Store in extension context
                context.getStore(NAMESPACE).put(TEST_RESULT_KEY, result);
                // Set thread-local for StepProxy
                M00NStep.setCurrentTest(result);
            }
        } catch (Exception e) {
            log.warn("[M00NExtension] beforeEach failed: {}", e.getMessage());
        }
    }
    
    /** Opens a result for the test in this context, or returns null when there is no run. */
    private TestResult startTest(ExtensionContext context) {
        // Extract display names for titlePath
        String suiteName = getSuiteDisplayName(context);
        
        // Get test name: prefer @DisplayName on method, fallback to method name.
        // Appends [TC-N] markers from @TestCaseId so the ingest service auto-links cases.
        String testName = getTestDisplayNameWithCaseIds(context);
        
        // Get retry attempt from context (handles @RetryingTest)
        // attempt is 1-indexed, retry is 0-indexed
        int attempt = getRetryAttemptFromContext(context);
        int retry = attempt > 0 ? attempt - 1 : 0;
        
        // Keep actual class name for filePath
        String className = context.getRequiredTestClass().getName();
        
        // Pass retry count to startTest so it's included in the API request
        TestResult result = M00NReporter.getInstance()
            .startTest(suiteName, testName, className, retry, context.getUniqueId());
        if (result != null) {
            log.debug("[M00NExtension] Test started: suite='{}', test='{}', retry={}, uniqueId='{}'", 
                suiteName, testName, retry, context.getUniqueId());
        }
        return result;
    }
    
    @Override
    public void afterEach(ExtensionContext context) {
        // Clean up thread-locals
        M00NStep.clearCurrentTest();
        M00NPlaywright.clear();  // Clean up Playwright registrations
    }
    
    /**
     * Intercept test method execution to catch results BEFORE JUnit Pioneer's retry logic.
     * This ensures each retry attempt is properly reported, not just the final result.
     */
    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                    ReflectiveInvocationContext<Method> invocationContext,
                                    ExtensionContext extensionContext) throws Throwable {
        interceptTest(invocation, extensionContext);
    }
    
    /**
     * Intercept test template method execution (for @RetryingTest, @ParameterizedTest, etc.).
     * This ensures each retry attempt is properly reported.
     */
    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext,
                                            ExtensionContext extensionContext) throws Throwable {
        interceptTest(invocation, extensionContext);
    }
    
    /**
     * Reports one dynamic test of a @TestFactory. No @BeforeEach, @AfterEach or TestWatcher runs
     * around it, so its whole life is here: the end of the body is the end of the test.
     *
     * <p>JUnit 6 has only this form of the method, and drops the one without the invocation
     * context without a word: an override of it would simply never be called.</p>
     */
    @Override
    public void interceptDynamicTest(Invocation<Void> invocation,
                                     DynamicTestInvocationContext invocationContext,
                                     ExtensionContext extensionContext) throws Throwable {
        if (!startDynamicTest(extensionContext)) {
            invocation.proceed();
            return;
        }
        
        try {
            invocation.proceed();
        } catch (Throwable t) {
            // Nothing retries a dynamic test, so an abort always means that it gave up.
            finishDynamicTest(extensionContext,
                t instanceof org.opentest4j.TestAbortedException ? "skipped" : "failed", t);
            throw t;
        }
        finishDynamicTest(extensionContext, "passed", null);
    }
    
    private boolean startDynamicTest(ExtensionContext context) {
        try {
            M00NReporter reporter = M00NReporter.getInstance();
            if (!reporter.isEnabled()) return false;
            
            // From the test up to its factory: dynamic containers are segments in between.
            LinkedList<String> titles = new LinkedList<>();
            ExtensionContext factory = context;
            while (!isTestFactory(factory)) {
                titles.addFirst(factory.getDisplayName());
                factory = factory.getParent().orElseThrow();
            }
            Class<?> testClass = factory.getRequiredTestClass();
            titles.addFirst(containerTitle(testClass, factory.getRequiredTestMethod(), factory.getDisplayName()));
            
            TestResult result = reporter.startTest(
                suiteTitle(testClass), titles, testClass.getName(), 0, context.getUniqueId());
            if (result == null) return false;
            
            M00NStep.setCurrentTest(result);
            return true;
        } catch (Exception e) {
            log.warn("[M00NExtension] startDynamicTest failed: {}", e.getMessage());
            return false;
        }
    }
    
    private void finishDynamicTest(ExtensionContext context, String status, Throwable error) {
        try {
            M00NReporter.getInstance().completeTest(status, error, context.getUniqueId());
        } catch (Exception e) {
            log.warn("[M00NExtension] finishDynamicTest failed: {}", e.getMessage());
        } finally {
            M00NStep.clearCurrentTest();
        }
    }
    
    /** A dynamic test has no element of its own, so this is true for the factory method alone. */
    private static boolean isTestFactory(ExtensionContext context) {
        return AnnotationSupport.isAnnotated(context.getElement(), TestFactory.class);
    }
    
    /**
     * Common test interception logic for both regular tests and test templates.
     * 
     * IMPORTANT: Captures Playwright artifacts IMMEDIATELY on failure,
     * BEFORE re-throwing the exception. This ensures capture happens before
     * any @AfterEach or other extensions that might close the browser context.
     */
    private void interceptTest(Invocation<Void> invocation, ExtensionContext extensionContext) throws Throwable {
        TestResult testResult = getTestResultSafely(extensionContext);
        
        if (testResult == null) {
            // Reporter not tracking this test, just proceed
            invocation.proceed();
            return;
        }
        
        try {
            invocation.proceed();
            // A returned body is not a passed test yet: @AfterEach has not run, and a failing
            // teardown fails the test as far as JUnit and the exit code are concerned. The pass
            // is left to the TestWatcher callbacks below, which fire after every teardown with
            // the outcome JUnit settled on, and which also see an @Step recorded in @AfterEach.
            //
            // The failure path still reports from here: a retry extension catches the throw one
            // frame up, and past that point there is no attempt left to report.
        } catch (Throwable t) {
            // Mark test as failed
            M00NStep.markFailed();
            
            // CAPTURE PLAYWRIGHT ARTIFACTS IMMEDIATELY - before any @AfterEach runs!
            // This is critical when customers have their own extensions that close the context
            capturePlaywrightArtifacts(testResult, extensionContext);
            
            // Reported here, before a retry extension catches the throw. Classified rather than
            // assumed failed: an abandoned assumption is a skip.
            reportTestResult(extensionContext, classifyThrowable(t), t);
            throw t; // Re-throw so JUnit Pioneer can handle retry
        }
    }
    
    /**
     * Capture Playwright artifacts (screenshot, trace) immediately on failure.
     * 
     * First checks if test implements PlaywrightTestProvider for auto-registration,
     * then falls back to manual M00NPlaywright.setPage() registration.
     * 
     * This runs BEFORE @AfterEach, so the browser is still open.
     */
    private void capturePlaywrightArtifacts(TestResult testResult, ExtensionContext context) {
        if (testResult == null) return;
        
        String testId = testResult.getTestId();
        String testName = sanitizeFilename(context.getDisplayName());
        
        // Auto-register from PlaywrightTestProvider if test implements it
        // This allows customers to implement the interface instead of calling M00NPlaywright.setPage()
        autoRegisterFromProvider(context);
        
        // Capture screenshot first (before any state changes)
        if (M00NPlaywright.hasPage()) {
            log.debug("[M00NExtension] Capturing Playwright artifacts for: {}", testName);
            M00NPlaywright.captureScreenshot(testId);
            
            // Capture trace if context was registered
            if (M00NPlaywright.hasContext()) {
                M00NPlaywright.captureTrace(testId, testName);
            }
        }
    }
    
    /**
     * Auto-register Playwright objects for artifact capture.
     * 
     * Priority order:
     * 1. Manual registration via M00NPlaywright.setPage() - highest priority
     * 2. PlaywrightTestProvider interface - explicit contract
     * 3. Auto-detection via reflection - zero-config fallback
     * 
     * This enables ZERO code changes for customers - just add dependency + config!
     */
    private void autoRegisterFromProvider(ExtensionContext context) {
        // Already registered manually? Skip auto-detection
        if (M00NPlaywright.hasPage()) {
            return;
        }
        
        try {
            Object testInstance = context.getRequiredTestInstance();
            
            // Priority 1: Check if test implements PlaywrightTestProvider
            if (testInstance instanceof PlaywrightTestProvider provider) {
                Object page = provider.getPage();
                if (page != null) {
                    M00NPlaywright.setPage(page);
                    log.debug("[M00NExtension] Auto-registered Page from PlaywrightTestProvider");
                }
                
                if (!M00NPlaywright.hasContext()) {
                    Object browserContext = provider.getContext();
                    if (browserContext != null) {
                        M00NPlaywright.setContext(browserContext);
                        log.debug("[M00NExtension] Auto-registered Context from PlaywrightTestProvider");
                    }
                }
                return;
            }
            
            // Priority 2: Auto-detect Playwright fields via reflection (ZERO-CONFIG!)
            autoDetectPlaywrightFields(testInstance);
            
        } catch (Exception e) {
            log.debug("[M00NExtension] Could not auto-register Playwright: {}", e.getMessage());
        }
    }
    
    /**
     * Auto-detect Playwright Page and BrowserContext fields via reflection.
     * This enables ZERO code changes for customers migrating from other reporters.
     * 
     * Scans test instance (and parent classes) for fields of type:
     * - com.microsoft.playwright.Page
     * - com.microsoft.playwright.BrowserContext
     */
    private void autoDetectPlaywrightFields(Object testInstance) {
        Class<?> clazz = testInstance.getClass();
        
        // Scan class hierarchy (including parent classes)
        while (clazz != null && clazz != Object.class) {
            for (var field : clazz.getDeclaredFields()) {
                try {
                    // Handle Java 17+ module restrictions gracefully
                    try {
                        field.setAccessible(true);
                    } catch (RuntimeException e) {
                        // InaccessibleObjectException (Java 9+) or SecurityException
                        log.debug("[M00NExtension] Cannot access field {} (module restrictions): {}", 
                            field.getName(), e.getMessage());
                        continue;
                    }
                    
                    Object value = field.get(testInstance);
                    
                    if (value == null) continue;
                    
                    String typeName = value.getClass().getName();
                    
                    // Detect Playwright Page (including impl class)
                    if (!M00NPlaywright.hasPage() && isPlaywrightPage(value, typeName)) {
                        M00NPlaywright.setPage(value);
                        log.debug("[M00NExtension] Auto-detected Page field: {}.{}", 
                            clazz.getSimpleName(), field.getName());
                    }
                    
                    // Detect Playwright BrowserContext
                    if (!M00NPlaywright.hasContext() && isPlaywrightContext(value, typeName)) {
                        M00NPlaywright.setContext(value);
                        log.debug("[M00NExtension] Auto-detected BrowserContext field: {}.{}", 
                            clazz.getSimpleName(), field.getName());
                    }
                    
                } catch (Exception e) {
                    // Skip inaccessible fields
                    log.debug("[M00NExtension] Error accessing field {}: {}", field.getName(), e.getMessage());
                }
            }
            clazz = clazz.getSuperclass();
        }
    }
    
    /**
     * Check if object is a Playwright Page (handles impl classes and wrappers).
     */
    private boolean isPlaywrightPage(Object obj, String typeName) {
        // Direct Page implementation
        if (typeName.contains("playwright") && typeName.contains("Page")) {
            return true;
        }
        
        // Check interfaces
        for (Class<?> iface : obj.getClass().getInterfaces()) {
            if (iface.getName().equals("com.microsoft.playwright.Page")) {
                return true;
            }
        }
        
        return false;
    }
    
    /**
     * Check if object is a Playwright BrowserContext.
     */
    private boolean isPlaywrightContext(Object obj, String typeName) {
        // Direct BrowserContext implementation
        if (typeName.contains("playwright") && typeName.contains("BrowserContext")) {
            return true;
        }
        
        // Check interfaces
        for (Class<?> iface : obj.getClass().getInterfaces()) {
            if (iface.getName().equals("com.microsoft.playwright.BrowserContext")) {
                return true;
            }
        }
        
        return false;
    }
    
    private String sanitizeFilename(String name) {
        if (name == null) return "unknown";
        String sanitized = name.replaceAll("[^a-zA-Z0-9-_]", "_")
                               .replaceAll("_+", "_");
        return sanitized.substring(0, Math.min(sanitized.length(), 100));
    }
    
    /**
     * Report test result immediately. Used by interceptTestMethod to ensure
     * each retry attempt is reported, not just the final result.
     */
    private void reportTestResult(ExtensionContext context, String status, Throwable error) {
        try {
            TestResult testResult = getTestResultSafely(context);
            if (testResult == null) return;
            
            M00NReporter reporter = M00NReporter.getInstance();
            if (!reporter.isEnabled() || reporter.isCompleted(context.getUniqueId())) return;
            
            String suiteName = getSuiteDisplayName(context);
            String testName = getTestDisplayNameWithCaseIds(context);

            log.debug("[M00NExtension] Reporting test via interceptor: suite='{}', test='{}', status='{}', retry={}",
                suiteName, testName, status, testResult.getRetry());
            
            reporter.completeTest(status, error, context.getUniqueId());
        } catch (Exception e) {
            log.warn("[M00NExtension] reportTestResult failed: {}", e.getMessage());
        }
    }
    
    // =========================================================================
    // TestWatcher - Final test status
    // =========================================================================
    
    @Override
    public void testSuccessful(ExtensionContext context) {
        completeTest(context, "passed", null);
    }
    
    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        completeTest(context, "failed", cause);
    }
    
    /**
     * Decides whether a throwable that ended a test means "skipped" or "failed".
     *
     * <p>An abandoned assumption is a skip: {@code Assumptions.assumeTrue(false)} raises
     * {@code TestAbortedException} with a message beginning "Assumption failed" and no cause.</p>
     *
     * <p>A retry extension is the complication. JUnit Pioneer's {@code @RetryingTest} reports a
     * failed ATTEMPT the same way - through {@code TestAbortedException} - but wraps the real
     * failure, so a cause or an unrelated message means the test failed rather than opted out.</p>
     *
     * <p>Package-private and static so it can be tested directly, and so the interceptor and the
     * TestWatcher callbacks share one copy of the rule rather than each carrying its own.</p>
     */
    static String classifyThrowable(Throwable cause) {
        if (cause == null) {
            return "skipped";
        }
        if (!(cause instanceof org.opentest4j.TestAbortedException)) {
            return "failed";
        }
        if (cause.getCause() != null) {
            return "failed";
        }
        String message = cause.getMessage();
        if (message != null && !message.contains("Assumption")) {
            return "failed";
        }
        return "skipped";
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        completeTest(context, classifyThrowable(cause), cause);
    }
    
    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        try {
            M00NReporter reporter = M00NReporter.getInstance();
            if (!reporter.isEnabled()) return;
            
            String suiteName = getSuiteDisplayName(context);
            String testName = getTestDisplayNameWithCaseIds(context);
            String className = context.getRequiredTestClass().getName();

            // Disabled tests are always first run (retry=0)
            TestResult result = reporter.startTest(suiteName, testName, className, 0, context.getUniqueId());
            if (result != null) {
                reporter.completeTest("skipped", null, context.getUniqueId());
            }
        } catch (Exception e) {
            log.warn("[M00NExtension] testDisabled failed: {}", e.getMessage());
        }
    }
    
    private void completeTest(ExtensionContext context, String status, Throwable error) {
        try {
            M00NReporter reporter = M00NReporter.getInstance();
            if (!reporter.isEnabled()) return;
            
            String key = context.getUniqueId();
            if (reporter.isCompleted(key)) {
                log.debug("[M00NExtension] Test already reported by interceptor, skipping TestWatcher callback");
                return;
            }
            
            // A constructor or another extension can end a test before our beforeEach is reached.
            if (reporter.getActiveTest(key) == null && startTest(context) == null) return;
            
            reporter.completeTest(status, error, key);
        } catch (Exception e) {
            log.warn("[M00NExtension] completeTest failed: {}", e.getMessage());
        }
    }
    
    /**
     * Safely get TestResult from context store, handling closed store gracefully.
     * JUnit 5 closes the store between retry attempts in @RetryingTest, which can
     * cause "NamespacedHierarchicalStore cannot be modified after closed" errors.
     */
    private TestResult getTestResultSafely(ExtensionContext context) {
        try {
            return context.getStore(NAMESPACE).get(TEST_RESULT_KEY, TestResult.class);
        } catch (Exception e) {
            // Store is closed (e.g., between retry attempts)
            log.debug("[M00NExtension] Store already closed, using thread-local fallback");
            return M00NStep.current().orElse(null);
        }
    }
    
    // =========================================================================
    // Helpers
    // =========================================================================
    
    /**
     * Gets the suite display name from @DisplayName on class or simple class name.
     */
    private String getSuiteDisplayName(ExtensionContext context) {
        return suiteTitle(context.getRequiredTestClass());
    }
    
    /** Shared with the listener, so that a failure of the class stands beside its tests. */
    static String suiteTitle(Class<?> testClass) {
        DisplayName annotation = testClass.getAnnotation(DisplayName.class);
        if (annotation != null && !annotation.value().isEmpty()) {
            return annotation.value();
        }
        
        return testClass.getSimpleName();
    }
    
    /**
     * Gets the test display name from @DisplayName on method or context display name.
     * For @RetryingTest, extracts the base name by stripping the attempt suffix.
     * For @ParameterizedTest, uses the full context display name (includes parameters).
     */
    private String getTestDisplayName(ExtensionContext context) {
        try {
            var method = context.getRequiredTestMethod();
            String uniqueId = context.getUniqueId();
            boolean isTestTemplate = uniqueId.contains("test-template-invocation");
            
            // Check for @DisplayName on method
            // BUT: For test templates (parameterized/repeated), we MUST use context display name
            // to get the unique invocation name including parameters/index
            DisplayName displayName = method.getAnnotation(DisplayName.class);
            if (displayName != null && !displayName.value().isEmpty() && !isTestTemplate) {
                return displayName.value();
            }
            
            // Use context.getDisplayName() for all other cases
            // This correctly handles:
            // - @ParameterizedTest: "1: Test name with params [value1] [value2]"
            // - @RepeatedTest: "repetition 1 of 5"
            // - Regular tests: method name or custom display name
            String contextDisplayName = context.getDisplayName();
            
            if (contextDisplayName != null && !contextDisplayName.isEmpty()) {
                // For @RetryingTest, strip the attempt suffix
                // e.g., "🔄 Flaky test - Attempt 1" -> "🔄 Flaky test"
                if (RETRY_PATTERN.matcher(contextDisplayName).find()) {
                    String baseName = RETRY_PATTERN.matcher(contextDisplayName)
                        .replaceAll("")
                        .replaceAll("\\s*[-–]\\s*$", "")  // Remove trailing dashes
                        .trim();
                    if (!baseName.isEmpty()) {
                        return baseName;
                    }
                }
                
                // An invocation index on its own is not a name. The branch above prefers the
                // invocation's display name, which carries the arguments for @ParameterizedTest
                // but is only "[1]" or "[2]" for JUnit Pioneer's @RetryingTest.
                if (isBareInvocationIndex(contextDisplayName)) {
                    if (displayName != null && !displayName.value().isEmpty()) {
                        return displayName.value();
                    }
                    return humanizeMethodName(method.getName());
                }

                // Return context display name as-is (includes parameterized test info)
                return contextDisplayName;
            }
            
            // Ultimate fallback to method name (humanized)
            return humanizeMethodName(method.getName());
        } catch (Exception e) {
            // Fallback to context display name
            return context.getDisplayName();
        }
    }
    
    /**
     * True when a display name is nothing but an invocation index: "[1]", "[2]".
     *
     * <p>Package-private and static so it can be tested without an ExtensionContext. The rule is
     * deliberately narrow - a parameterized invocation named "[chromium]" carries information and
     * must be left alone, so only digits count.</p>
     */
    static boolean isBareInvocationIndex(String displayName) {
        if (displayName == null) {
            return false;
        }
        String trimmed = displayName.trim();
        if (trimmed.length() < 3 || trimmed.charAt(0) != '[' || trimmed.charAt(trimmed.length() - 1) != ']') {
            return false;
        }
        for (int i = 1; i < trimmed.length() - 1; i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Converts camelCase method name to readable format.
     * e.g., "testUserLogin" -> "Test user login"
     */
    private String humanizeMethodName(String methodName) {
        if (methodName == null || methodName.isEmpty()) {
            return methodName;
        }
        
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < methodName.length(); i++) {
            char c = methodName.charAt(i);
            if (i == 0) {
                result.append(Character.toUpperCase(c));
            } else if (Character.isUpperCase(c)) {
                result.append(' ').append(Character.toLowerCase(c));
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }
    
    /**
     * Same as {@link #getTestDisplayName(ExtensionContext)} but appends
     * {@code [TC-N]} markers for every case number resolved from
     * {@link com.m00nreport.reporter.annotations.TestCaseId}. The ingest
     * service's existing extractor picks these up and links the cases.
     *
     * <p>Idempotent: produces the same string within an invocation so the
     * reporter's startTest / completeTest lookup keys match.</p>
     */
    private String getTestDisplayNameWithCaseIds(ExtensionContext context) {
        return withCaseIds(getTestDisplayName(context), resolveTestCaseNumbers(context));
    }

    /**
     * The title of a method that is no test itself: a factory, or a template that failed before
     * its invocations. Cases linked one per invocation have nothing to link to here.
     */
    static String containerTitle(Class<?> testClass, Method method, String displayName) {
        TestCaseId annotation = findTestCaseId(testClass, method);
        if (annotation == null || annotation.parametrized()) {
            return displayName;
        }
        return withCaseIds(displayName, parseCaseNumbers(annotation));
    }

    private static String withCaseIds(String base, List<Integer> caseNumbers) {
        if (caseNumbers.isEmpty()) {
            return base;
        }
        StringBuilder sb = new StringBuilder(base);
        for (int num : caseNumbers) {
            // Skip a marker the display name already carries: @DisplayName("login [TC-1]")
            // beside @TestCaseId("1") is a reasonable pairing and must not double the marker.
            String marker = " [TC-" + num + "]";
            if (sb.indexOf(marker.trim()) < 0) {
                sb.append(marker);
            }
        }
        return sb.toString();
    }

    /**
     * Resolves {@link com.m00nreport.reporter.annotations.TestCaseId} for the
     * current invocation. Method-level annotation overrides class-level.
     *
     * <p>Mapping rules:</p>
     * <ul>
     *   <li>{@code parametrized=true} on a test template invocation:
     *       returns {@code [value[N-1]]} where N is the 1-based invocation index.</li>
     *   <li>{@code parametrized=false} or non-template test: returns all parsed values
     *       (all cases linked to this single execution).</li>
     *   <li>Misuse (parametrized=true on non-template): logs a warning and
     *       returns the first value only.</li>
     * </ul>
     */
    private List<Integer> resolveTestCaseNumbers(ExtensionContext context) {
        try {
            TestCaseId annotation =
                findTestCaseId(context.getRequiredTestClass(), context.getTestMethod().orElse(null));
            if (annotation == null) {
                return List.of();
            }

            List<Integer> values = parseCaseNumbers(annotation);
            if (values.isEmpty()) {
                return List.of();
            }

            boolean isTemplate = context.getUniqueId().contains("test-template-invocation");

            if (annotation.parametrized()) {
                if (!isTemplate) {
                    log.warn("[M00NExtension] @TestCaseId(parametrized=true) on non-template test '{}'; using first value only",
                        context.getDisplayName());
                    return List.of(values.get(0));
                }
                int invocation = extractInvocationIndex(context.getUniqueId());
                if (invocation < 1) {
                    return List.of();
                }
                if (invocation > values.size()) {
                    log.warn("[M00NExtension] @TestCaseId(parametrized=true): invocation #{} exceeds value count {} for '{}'",
                        invocation, values.size(), context.getDisplayName());
                    return List.of();
                }
                return List.of(values.get(invocation - 1));
            }

            // Non-parametrized: link all values to every invocation
            return values;
        } catch (Exception e) {
            log.debug("[M00NExtension] @TestCaseId resolution failed: {}", e.getMessage());
            return List.of();
        }
    }

    private static TestCaseId findTestCaseId(Class<?> testClass, Method method) {
        TestCaseId annotation = method != null ? method.getAnnotation(TestCaseId.class) : null;
        return annotation != null ? annotation : testClass.getAnnotation(TestCaseId.class);
    }

    private static List<Integer> parseCaseNumbers(TestCaseId annotation) {
        List<Integer> values = new ArrayList<>();
        for (String token : annotation.value().split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) continue;
            try {
                values.add(Integer.parseInt(trimmed));
            } catch (NumberFormatException nfe) {
                log.warn("[M00NExtension] @TestCaseId: skipping non-numeric value '{}'", trimmed);
            }
        }
        return values;
    }

    /**
     * Extracts the 1-based invocation index from a test template unique ID.
     * Returns -1 if no invocation segment is present.
     */
    private int extractInvocationIndex(String uniqueId) {
        if (uniqueId == null) return -1;
        Matcher matcher = INVOCATION_INDEX_PATTERN.matcher(uniqueId);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        return -1;
    }

    /**
     * Parses retry information from test display name.
     * Only matches JUnit Pioneer's @RetryingTest "Attempt N" pattern.
     * Does NOT match parameterized test patterns like "[1]" or "#1".
     */
    private RetryInfo parseRetryInfo(String displayName) {
        if (displayName == null || displayName.isEmpty()) {
            return new RetryInfo("", 0);  // Empty string instead of null to avoid NPE
        }
        
        Matcher matcher = RETRY_PATTERN.matcher(displayName);
        
        if (matcher.find()) {
            int attempt = Integer.parseInt(matcher.group(1));
            // Remove the attempt suffix from the name
            String cleanName = displayName.substring(0, matcher.start()).trim();
            // Remove trailing delimiters
            cleanName = cleanName.replaceAll("\\s*[:\\-–]\\s*$", "").trim();
            
            log.debug("[M00NExtension] parseRetryInfo: input='{}', matched='{}', attempt={}", 
                displayName, matcher.group(0), attempt);
            
            return new RetryInfo(cleanName.isEmpty() ? displayName : cleanName, attempt);
        }
        
        log.debug("[M00NExtension] parseRetryInfo: input='{}', no match found", displayName);
        return new RetryInfo(displayName, 0);
    }
    
    /**
     * Gets retry attempt from extension context.
     * 
     * IMPORTANT: Only JUnit Pioneer's @RetryingTest creates actual retries.
     * Other test templates (@ParameterizedTest, @RepeatedTest) use invocation numbers
     * that are NOT retries and should NOT be counted.
     * 
     * JUnit Pioneer's @RetryingTest default display name includes "Attempt N":
     * - "Attempt 1", "Attempt 2", etc.
     * - Or custom: "My Test - Attempt 3"
     * 
     * We ONLY detect retries from the explicit "Attempt N" pattern in display names.
     */
    private int getRetryAttemptFromContext(ExtensionContext context) {
        String displayName = context.getDisplayName();
        
        log.debug("[M00NExtension] getRetryAttemptFromContext - displayName='{}'", displayName);
        
        // Only parse "Attempt N" from display name - this is JUnit Pioneer's @RetryingTest pattern
        // Do NOT use unique ID patterns like [test-template-invocation:#N] - those are 
        // sequential invocation counters for ALL test templates, not retry indicators!
        RetryInfo info = parseRetryInfo(displayName);
        if (info.attempt > 0) {
            log.debug("[M00NExtension] Found retry attempt {} from displayName", info.attempt);
            return info.attempt;
        }
        
        // JUnit Pioneer 2.x names its invocations "[1]" and "[2]", not "Attempt N". A bracketed
        // index is not a retry in general - @ParameterizedTest names invocations the same way - so
        // it counts as an attempt only on a method that declares a retrying test.
        if (isRetryingTest(context)) {
            Matcher indexMatcher = INVOCATION_INDEX_PATTERN.matcher(context.getUniqueId());
            if (indexMatcher.find()) {
                int attempt = Integer.parseInt(indexMatcher.group(1));
                log.debug("[M00NExtension] Retrying test, attempt {} from invocation index", attempt);
                return attempt;
            }
        }

        log.debug("[M00NExtension] No retry attempt detected (not @RetryingTest), returning 0");
        return 0;
    }

    /**
     * True when the test method declares a retrying test.
     *
     * <p>Matched by annotation SIMPLE NAME so this library does not take a compile dependency on
     * JUnit Pioneer, which is optional for consumers - the reporter must work in a project that
     * has never heard of it.</p>
     */
    private boolean isRetryingTest(ExtensionContext context) {
        try {
            for (java.lang.annotation.Annotation annotation :
                    context.getRequiredTestMethod().getAnnotations()) {
                if (isRetryingAnnotationName(annotation.annotationType().getSimpleName())) {
                    return true;
                }
            }
        } catch (Exception e) {
            // no test method in this context; not a retry
        }
        return false;
    }

    /** Package-private and static so the name list can be tested without a JUnit context. */
    static boolean isRetryingAnnotationName(String simpleName) {
        return "RetryingTest".equals(simpleName) || "Retry".equals(simpleName);
    }
    
    private static class RetryInfo {
        final String cleanName;
        final int attempt;
        
        RetryInfo(String cleanName, int attempt) {
            this.cleanName = cleanName;
            this.attempt = attempt;
        }
    }
}
