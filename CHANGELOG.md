# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.7.0] - 2026-12-27

A launch now looks the way the build does, neither better nor worse. No title of an ordinary test has changed, so its history continues.

### Fixed
- A failure that belongs to no test is now a failed result with JUnit's own exception, instead of nothing at all under a launch that said "passed" or "finished". A class whose `@BeforeAll` or `@AfterAll` throws gets `Class setup failed` or `Class teardown failed` beside its tests. A method whose `@MethodSource` throws is reported under its own name, and a global resource that fails to close under the name of the engine.
- `@TestFactory`: every dynamic test is a result of its own, below the name of the factory, with dynamic containers as levels in between. Steps and attachments made in a dynamic test belong to it. The factory used to be opened as a test that nothing completed, which made every launch with one red and left its dynamic tests out. Results of dynamic tests are sent in the background, several at a time, and all of them before the launch ends, so a factory of thousands does not wait for the network.
- The status of a launch is JUnit's own verdict. A test that passed on its retry no longer fails the launch, and a failure is never missed: neither one that has no test, nor one in a class the extension does not watch, nor one of two invocations that share a display name.
- The status of a test is JUnit's own as well. `Assumptions.abort("...")` and JUnit Pioneer's `@ExpectedToFail` are skipped with their reason, and a test whose exception an extension handled is passed. All three used to be failed, in a build that was green. An attempt that `@RetryingTest` repeats stays failed with its error, because that is what makes a test flaky.
- Every failed test is reported. One that failed before `@BeforeEach`, in the constructor of its class or while JUnit prepared its extensions, was left out, and so was one in a class or an engine that the extension does not watch.
- Tests that a test runs inside itself, with a `Launcher` or `EngineTestKit` of its own, are no longer reported into the launch, and no longer close it. Fixtures that fail on purpose used to turn it red.
- A server that asks for a pause with `Retry-After`, because it accepts only so many requests a minute, gets it: the reporter waits up to a minute and sends the rest. It used to count the refusals as failures and give up on the launch.
- Once the reporter has given up on a server it sends nothing more. The starts of the remaining tests used to queue up all the same.
- A step added with `addStep` and never completed ends with its test, instead of showing as running for good.
- A test that leaves its thread interrupted is reported. Its result was never sent, and the launch showed it as failed.

### Changed
- A failed test is reported once JUnit has decided, after its `@AfterEach`, the way a passed test always was. Its duration and its steps now include the teardown.

## [1.6.0] - 2026-08-22

### Security
- The client no longer follows HTTP redirects. The project API key travels in `X-API-Key`, a custom header, and a client drops only the standard `Authorization` header when a redirect crosses to another host, so a redirect from the configured server could have delivered the key to any host it named. The ingest API does not redirect, so one is now reported as an error instead.
- An attachment's content type is sent only when it is a plain `type/subtype`; anything else uploads as `application/octet-stream`, which is what the server records for a part that declares no type. A quoted parameter value may hold a CR or LF, which ends the multipart part header and injects a line into an authenticated upload. Attachment names were already safe: OkHttp percent-encodes CR, LF and `"` in a part filename.

## [1.5.1] - 2026-05-27

### Changed
- The reporter no longer auto-injects `framework=JUnit 5` and `language=Java` into every launch's attribute list. These two badges added no information and cluttered every project's dashboard. Users who want them back can set them explicitly via `m00n.attribute.framework=JUnit` and `m00n.attribute.language=Java`.

## [1.5.0] - 2026-05-26

### Changed
- **Step streaming is now batched.** Per-step events used to fire one HTTP POST each; they now coalesce in a 200 ms / 100-step window, mirroring the JS Playwright reporter. Under parallel test load (many `@Step` calls), this cuts step-stream HTTP traffic by 10–100× without changing the dashboard's real-time experience.
- Same endpoint (`/api/ingest/v2/steps/stream`) and payload shape (`{ items: [...] }`) - backend unchanged.
- Failure mode is still fire-and-forget; if a batch POST drops, the test's final `/test/complete` payload still carries the full step list, so the dashboard stays consistent.

### Added
- `StepBatcher` - thread-safe, size-or-time bounded buffer with a single-threaded daemon scheduler. Producers never block on network I/O.

## [1.4.1] - 2026-05-26

### Security
- Bump `com.google.code.gson:gson` 2.11.0 → 2.14.0 to address CVSS 6.9 (Medium) vulnerability flagged on the older version. Gson is used internally for serializing reporter payloads - no API change.

## [1.4.0] - 2026-05-26

### Added
- **`@TestCaseId` annotation** - declarative linking of JUnit 5 tests to M00N test cases, ReportPortal-compatible syntax:
  - `@TestCaseId("634207")` - link a single test to one case.
  - `@TestCaseId("634199, 634203, 634205")` - link a single non-parametrized test to multiple cases (one autotest covering several acceptance criteria).
  - `@TestCaseId(parametrized = true, value = "634199, 634203, ...")` on `@ParameterizedTest` - invocation N links to `value[N-1]`.
  - Class-level annotation acts as a fallback; method-level fully overrides class-level.
  - Multiple `@Test` methods may share the same case number, aggregating coverage from multiple autotests on one case.
- Reporter injects `[TC-N]` markers into the test display name; the existing M00N ingest extractor resolves them to case IDs - **no backend changes required**.

## [1.2.4] - 2026-01-14

### Fixed
- **Critical: @ParameterizedTest name mismatch** - Fixed bug where parameterized tests would show "No active test found" and stay in "RUNNING" state forever
  - Root cause: `getTestDisplayName()` was falling back to method name instead of using `context.getDisplayName()` which includes parameter values
  - Now correctly uses context display name for @ParameterizedTest, @RepeatedTest, and all test templates
  - Example: `"1: Test with params [value1] [value2]"` now matches correctly between start and complete
- **Critical: TestWatcher lifecycle order** - Fixed "No active test found" warnings for ALL tests
  - Root cause: `afterEach` was clearing `reportedInCurrentTest` flag BEFORE TestWatcher callbacks ran
  - TestWatcher callbacks (`testSuccessful`, `testFailed`) run AFTER `afterEach` in JUnit 5
  - Fix: Don't clear the flag in `afterEach`; it's reset in `beforeEach` for the next test

## [1.2.3] - 2026-01-14

### Fixed (Code Review Feedback)
- **DRY: Primitive array formatters** - Extracted common logic into `formatPrimitiveArrayGeneric()` using `IntFunction<String>`, eliminating duplicate code across 8 overloads
- **Security: setAccessible() handling** - Added graceful handling for Java 17+ module restrictions (`InaccessibleObjectException`), with debug logging instead of silent failures
- **Robustness: Video filename extraction** - Video attachments now use actual filename from path (e.g., `test-video.webm`) instead of hardcoded `video.webm`
- **Robustness: Null checks** - Added null check for video path supplier return value to prevent NPE
- **Robustness: parseRetryInfo null safety** - Returns empty string instead of null displayName to prevent downstream NPEs
- **Constants: Configurable limits** - Extracted magic numbers to named constants:
  - `MAX_ARG_LENGTH = 200` - Step argument truncation limit
  - `MAX_ARRAY_ITEMS = 5` - Array items before truncation
- **Duplicate artifact prevention** - Added `SCREENSHOT_CAPTURED` and `TRACE_CAPTURED` thread-local flags to prevent duplicate attachments when both M00NExtension and base test classes attempt to capture artifacts

### Added
- `M00NPlaywright.isScreenshotCaptured()` - Check if screenshot already captured for current test
- `M00NPlaywright.isTraceCaptured()` - Check if trace already captured for current test
- `M00NPlaywright.markScreenshotCaptured()` - Mark screenshot as captured (for manual capture)
- `M00NPlaywright.markTraceCaptured()` - Mark trace as captured (for manual capture)

## [1.2.2] - 2026-01-14

### Added
- **Automatic Playwright artifact capture** - Screenshots and traces captured on test failure:
  - Works with ANY custom base test class or extension (no inheritance required!)
  - Artifacts captured IMMEDIATELY on failure, BEFORE any `@AfterEach` runs
  - Compatible with custom extensions that close browser in teardown
- **Zero-config Playwright detection** - No code changes needed!
  - Auto-detects `Page` and `BrowserContext` fields via reflection
  - Just add dependency + config file, run tests
  - Scans class hierarchy (parent classes too)
- **`PlaywrightTestProvider` interface** - Optional explicit contract:
  - Implement `getPage()` and `getContext()` if you prefer explicit registration
  - Useful for wrapper classes like `MainPage`
- **`M00NPlaywright` utility class** - Alternative manual registration API:
  - `M00NPlaywright.setPage(page)` - enables screenshot capture on failure
  - `M00NPlaywright.setContext(context)` - enables trace capture on failure
  - Uses reflection to avoid compile-time Playwright dependency
- **`M00NPlaywrightExtension`** - Optional extension for video capture:
  - Only needed if you want video recording (requires context close first)
- **`@Step` placeholder support** - Step titles now support parameter placeholders:
  - `{paramName}` - replaced with parameter value by name (e.g., `@Step("Opening {url}")`)
  - `{0}`, `{1}`, `{2}` - replaced with parameter value by index
  - Long strings (>200 chars) are automatically truncated
  - Arrays are formatted nicely with item count
- **`@ParameterizedTest` compatibility** - Parameterized tests now work correctly with unique test names

### Fixed
- **Critical: Incorrect retry count detection** - Fixed bug where parameterized test invocation numbers (e.g., `#599`, `#1599`) were incorrectly interpreted as retry attempts
- Retry detection now ONLY matches explicit "Attempt N" patterns from JUnit Pioneer's `@RetryingTest`
- `[test-template-invocation:#N]` patterns in unique IDs are no longer treated as retry indicators
- Tests without `@RetryingTest` now correctly show retry=0 instead of high invocation numbers

## [1.2.1] - 2026-01-14

### Fixed
- **@RetryingTest compatibility** - Fixed "NamespacedHierarchicalStore cannot be modified after it has been closed" error
- Attachments now display correctly when using `@RetryingTest` with retries
- Used thread-local tracking instead of extension context store for reported status
- Added safe fallback when accessing test context after store closure

## [1.2.0] - 2026-01-14

### Added
- **Bundled `aop.xml`** - Users no longer need to create their own AspectJ configuration file
- **Transitive AspectJ runtime** - `aspectjrt` is now included automatically

### Changed
- Simplified setup - only need to add `aspectjweaver` dependency and `-javaagent`
- Updated documentation to reflect zero-config AspectJ approach

### Removed
- Manual `aop.xml` creation requirement (it's bundled in the JAR)
- Manual `aspectjrt` dependency requirement (it's transitive now)

## [1.1.0] - 2026-01-14

### Added
- **AspectJ-based step tracking** - Automatic `@Step` interception without StepProxy or PageFactory
- `M00NStepAspect` for load-time weaving of `@Step` annotated methods
- Zero-boilerplate step tracking - just annotate methods and they're tracked!

### Changed
- Recommended approach is now AspectJ (simpler, no factory classes needed)
- Updated documentation to reflect AspectJ-first approach
- Updated all examples to use concrete classes instead of interfaces

### Deprecated
- `StepProxy.create()` - still works but AspectJ is recommended
- Interface-based Page Objects - concrete classes are simpler with AspectJ

## [1.0.0] - 2026-01-14

### Added
- Initial release of M00N JUnit 5 Reporter
- Real-time test result streaming via WebSocket
- JUnit 5 extension with automatic registration via ServiceLoader

### Step Tracking
- `@Step` annotation for Page Object methods
- `StepProxy.create()` for manual step tracking (legacy approach)
- Steps appear in M00N Report with timing and status
- Manual step API via `TestResult.addStep()`

### Retry Support
- Full support for JUnit Pioneer's `@RetryingTest`
- Each retry attempt tracked separately
- Flaky test detection and marking

### Attachments
- Screenshot attachment via `AttachmentData.screenshot()`
- Video attachment via `AttachmentData.video()`
- Trace attachment via `AttachmentData.trace()`
- Log attachment via `AttachmentData.log()`
- Generic file attachment via `AttachmentData.file()`
- Async upload with retry logic

### Playwright Integration
- `M00NStep.current()` for current test access
- `M00NStep.isCurrentTestFailed()` for conditional artifact capture
- Base test class pattern for artifact capture

### Configuration
- `m00n.properties` file configuration
- Environment variable support
- System property overrides
- Multiple configuration sources with precedence

### Properties
| Property | Description |
|----------|-------------|
| `m00n.serverUrl` | Ingest server URL (required) |
| `m00n.apiKey` | Project API key (required) |
| `m00n.enabled` | Enable/disable reporter |
| `m00n.launch` | Run name |
| `m00n.tags` | Comma-separated tags |
| `m00n.debug` | Enable debug logging |
| `m00n.timeout` | HTTP timeout (ms) |
| `m00n.maxRetries` | Max retry attempts |
| `m00n.attribute.*` | Custom attributes |

### Other
- Thread-safe parallel test execution
- `@DisplayName` support for readable test titles
- Graceful error handling
- Connection pooling for HTTP client
- AtomicInteger counters for thread safety

[Unreleased]: https://github.com/m00nsolutions/m00n-junit-reporter/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/m00nsolutions/m00n-junit-reporter/releases/tag/v1.0.0
