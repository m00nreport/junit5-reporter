package com.m00nreport.reporter;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Runs fixture classes through the real JUnit launcher and keeps what the reporter sent.
 *
 * <p>The run is opened and closed by the reporter's own listener, which the launcher finds the way
 * it does in a user's build, so the status in run/end is the one a user would get.</p>
 */
final class RecordedRun {

    /** What a user's junit-platform.properties holds. */
    static final Map<String, String> AUTODETECT =
            Map.of("junit.jupiter.extensions.autodetection.enabled", "true");

    static final Map<String, String> PARALLEL = Map.of(
            "junit.jupiter.extensions.autodetection.enabled", "true",
            "junit.jupiter.execution.parallel.enabled", "true",
            "junit.jupiter.execution.parallel.mode.default", "concurrent",
            "junit.jupiter.execution.parallel.config.strategy", "fixed",
            "junit.jupiter.execution.parallel.config.fixed.parallelism", "4");

    private final List<String> paths = Collections.synchronizedList(new ArrayList<>());
    private final List<JsonObject> bodies = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> answeredStarts = ConcurrentHashMap.newKeySet();
    private final AtomicInteger earlyResults = new AtomicInteger();
    private final AtomicInteger resultsAtOnce = new AtomicInteger();
    private final AtomicInteger mostResultsAtOnce = new AtomicInteger();
    private final AtomicInteger allowed = new AtomicInteger(Integer.MAX_VALUE);
    private long delayMillis;
    private TestExecutionSummary summary;

    private RecordedRun() {
    }

    static RecordedRun of(Class<?>... fixtures) {
        return with(AUTODETECT, fixtures);
    }

    static RecordedRun with(Map<String, String> parameters, Class<?>... fixtures) {
        return new RecordedRun().execute(true, 200, parameters, List.<Class<?>[]>of(fixtures));
    }

    /** A launch per class with one launcher, the way a build tool repeats failed tests. */
    static RecordedRun oneAfterAnother(Class<?>... fixtures) {
        List<Class<?>[]> launches = new ArrayList<>();
        for (Class<?> fixture : fixtures) {
            launches.add(new Class<?>[] {fixture});
        }
        return new RecordedRun().execute(true, 200, AUTODETECT, launches);
    }

    /** No key and no server: the state of every forked pull request. */
    static RecordedRun disabled(Class<?>... fixtures) {
        return new RecordedRun().execute(false, 200, AUTODETECT, List.<Class<?>[]>of(fixtures));
    }

    /** The run opens, and every call after that is refused. */
    static RecordedRun refused(Class<?>... fixtures) {
        return new RecordedRun().execute(true, 500, AUTODETECT, List.<Class<?>[]>of(fixtures));
    }

    /** Every answer takes a while, as it does over a network, and many can be under way at once. */
    static RecordedRun slowly(long delayMillis, Class<?>... fixtures) {
        RecordedRun run = new RecordedRun();
        run.delayMillis = delayMillis;
        return run.execute(true, 200, AUTODETECT, List.<Class<?>[]>of(fixtures));
    }

    /** After this many requests the server refuses, for the second it names in Retry-After. */
    static RecordedRun limited(int requests, Class<?>... fixtures) {
        RecordedRun run = new RecordedRun();
        run.delayMillis = 1;
        run.allowed.set(requests);
        return run.execute(true, 200, AUTODETECT, List.<Class<?>[]>of(fixtures));
    }

    private RecordedRun execute(boolean enabled, int status, Map<String, String> parameters,
                                List<Class<?>[]> launches) {
        HttpServer server = startServer(status);
        M00NReporter.resetForTesting();
        try {
            M00NReporter.initialize(M00NConfig.builder()
                    .enabled(enabled)
                    .serverUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .apiKey("m00n_test_key")
                    .launch("recorded run")
                    .maxRetries(1)
                    .build());
            Launcher launcher = LauncherFactory.create();
            SummaryGeneratingListener listener = new SummaryGeneratingListener();
            for (Class<?>[] fixtures : launches) {
                LauncherDiscoveryRequestBuilder request = LauncherDiscoveryRequestBuilder.request()
                        .configurationParameters(parameters);
                for (Class<?> fixture : fixtures) {
                    request.selectors(DiscoverySelectors.selectClass(fixture));
                }
                launcher.execute(request.build(), listener);
            }
            summary = listener.getSummary();
            awaitStarts();
        } finally {
            server.stop(0);
            M00NReporter.resetForTesting();
        }
        return this;
    }

    private HttpServer startServer(int status) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            if (delayMillis > 0) {
                server.setExecutor(Executors.newCachedThreadPool());
            }
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (allowed.getAndDecrement() <= 0) {
                    refuseForASecond(exchange);
                    return;
                }
                boolean opening = path.endsWith("/run/start");
                synchronized (paths) {
                    paths.add(path);
                    bodies.add(request.isEmpty() ? new JsonObject()
                            : JsonParser.parseString(request).getAsJsonObject());
                }
                takeAWhile(path, request);
                byte[] payload = (opening ? "{\"runId\":\"run-mock\"}" : "{\"ok\":true}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(opening ? 200 : status, payload.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(payload);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void refuseForASecond(HttpExchange exchange) throws IOException {
        // The first refused request starts the second after which everything is allowed again.
        if (allowed.get() == -1) {
            CompletableFuture.delayedExecutor(900, TimeUnit.MILLISECONDS)
                    .execute(() -> allowed.set(Integer.MAX_VALUE));
        }
        exchange.getResponseHeaders().add("Retry-After", "1");
        exchange.sendResponseHeaders(500, -1);
        exchange.close();
    }

    private void takeAWhile(String path, String request) {
        if (delayMillis == 0) {
            return;
        }
        boolean result = path.endsWith("/test/complete");
        String testId = path.contains("/test/") ? testId(JsonParser.parseString(request).getAsJsonObject()) : "";
        if (result) {
            mostResultsAtOnce.accumulateAndGet(resultsAtOnce.incrementAndGet(), Math::max);
            if (!answeredStarts.contains(testId)) {
                earlyResults.incrementAndGet();
            }
        }
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (result) {
            resultsAtOnce.decrementAndGet();
        } else if (path.endsWith("/test/start")) {
            answeredStarts.add(testId);
        }
    }

    /** test/start is fire-and-forget, so the last of them can still be on its way. */
    private void awaitStarts() {
        long deadline = System.currentTimeMillis() + 2000;
        while (sent("/test/start").size() < sent("/test/complete").size()
                && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // ------------------------------------------------------------------- what was sent

    List<String> paths() {
        synchronized (paths) {
            return List.copyOf(paths);
        }
    }

    List<JsonObject> sent(String suffix) {
        List<JsonObject> found = new ArrayList<>();
        synchronized (paths) {
            for (int i = 0; i < paths.size(); i++) {
                if (paths.get(i).endsWith(suffix)) {
                    found.add(bodies.get(i));
                }
            }
        }
        return found;
    }

    /** How many test/complete requests the server had at one time. */
    int mostResultsAtOnce() {
        return mostResultsAtOnce.get();
    }

    /** The results that arrived before the test/start of their test was answered. */
    int earlyResults() {
        return earlyResults.get();
    }

    /** Every result as "status: suite > test", sorted, with "#n" behind a retry. */
    List<String> results() {
        return sent("/test/complete").stream().map(RecordedRun::describe).sorted()
                .collect(Collectors.toList());
    }

    /** The tests that were started and never completed: the server counts each as failed. */
    List<String> unfinished() {
        List<String> completed = sent("/test/complete").stream().map(RecordedRun::testId)
                .collect(Collectors.toList());
        return sent("/test/start").stream().filter(body -> !completed.contains(testId(body)))
                .map(body -> String.join(" > ", titles(body))).collect(Collectors.toList());
    }

    /** The one result with this last title segment. */
    JsonObject result(String lastSegment) {
        List<JsonObject> found = sent("/test/complete").stream()
                .filter(body -> titles(body).get(titles(body).size() - 1).equals(lastSegment))
                .collect(Collectors.toList());
        if (found.size() != 1) {
            throw new AssertionError(found.size() + " results named '" + lastSegment + "' in " + results());
        }
        return found.get(0);
    }

    /** The status in run/end, which has to be sent exactly once. */
    String verdict() {
        List<String> verdicts = verdicts();
        if (verdicts.size() != 1) {
            throw new AssertionError("expected one run/end, got " + verdicts);
        }
        return verdicts.get(0);
    }

    List<String> verdicts() {
        return sent("/run/end").stream().map(body -> body.get("status").getAsString())
                .collect(Collectors.toList());
    }

    /** What JUnit itself decided, which a build tool turns into the exit code. */
    boolean junitFailed() {
        return summary.getTotalFailureCount() > 0;
    }

    TestExecutionSummary summary() {
        return summary;
    }

    static String message(JsonObject result) {
        JsonElement message = result.getAsJsonObject("error").get("message");
        return message.isJsonNull() ? null : message.getAsString();
    }

    static List<String> strings(JsonArray array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.getAsString()));
        return values;
    }

    static List<String> steps(JsonObject result) {
        List<String> titles = new ArrayList<>();
        result.getAsJsonArray("steps").forEach(step ->
                titles.add(step.getAsJsonObject().get("title").getAsString()));
        return titles;
    }

    static String testId(JsonObject body) {
        return body.get("testId").getAsString();
    }

    private static List<String> titles(JsonObject body) {
        List<String> path = strings(body.getAsJsonArray("titlePath"));
        return path.subList(3, path.size());
    }

    private static String describe(JsonObject body) {
        int retry = body.get("retry").getAsInt();
        return body.get("status").getAsString() + ": " + String.join(" > ", titles(body))
                + (retry > 0 ? " #" + retry : "");
    }
}
