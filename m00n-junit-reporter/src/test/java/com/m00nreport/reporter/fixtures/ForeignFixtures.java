package com.m00nreport.reporter.fixtures;

import com.m00nreport.reporter.M00NStep;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestTemplateInvocationContext;
import org.junit.jupiter.api.extension.TestTemplateInvocationContextProvider;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;
import org.junit.platform.testkit.engine.EngineTestKit;

import java.util.List;
import java.util.stream.Stream;

/** Tests that run other tests, and tests that no extension gets to see. Never run by the build. */
public final class ForeignFixtures {

    private static final String AUTODETECT = "junit.jupiter.extensions.autodetection.enabled";

    private static final Class<?>[] RED_ON_PURPOSE = {
            ContainerFixtures.BeforeAllThrows.class,
            VerdictFixtures.Fails.class,
            VerdictFixtures.OnlyDisabled.class,
            VerdictFixtures.ConstructorThrows.class,
            DynamicFixtures.OneFails.class,
    };

    private ForeignFixtures() {
    }

    private static void step(String title) {
        M00NStep.current().ifPresent(test -> test.completeStep(test.addStep(title, "step"), true, null));
    }

    /** The way extensions are tested. The class inside is watched by the reporter as well. */
    public static class StartsALauncher {
        @Test
        void inner() {
            step("before");
            LauncherDiscoveryRequestBuilder request = LauncherDiscoveryRequestBuilder.request()
                    .configurationParameter(AUTODETECT, "true");
            for (Class<?> fixture : RED_ON_PURPOSE) {
                request.selectors(DiscoverySelectors.selectClass(fixture));
            }
            LauncherFactory.create().execute(request.build());
            step("after");
        }

        @Test
        void ok() {
        }
    }

    public static class StartsATestKit {
        @Test
        void inner() {
            step("before");
            EngineTestKit.Builder kit = EngineTestKit.engine("junit-jupiter")
                    .configurationParameter(AUTODETECT, "true");
            for (Class<?> fixture : RED_ON_PURPOSE) {
                kit.selectors(DiscoverySelectors.selectClass(fixture));
            }
            kit.execute();
            step("after");
        }

        @Test
        void ok() {
        }
    }

    @Suite
    @SelectClasses({
            ContainerFixtures.NestedSetupThrows.class,
            ContainerFixtures.OuterTeardownThrows.class,
            DynamicFixtures.Containers.class,
            VerdictFixtures.FailsThenPasses.class,
            VerdictFixtures.NeverRecovers.class,
            VerdictFixtures.OnlyDisabled.class,
    })
    public static class InASuite {
    }

    public static class ThrowingExtension implements Extension {
        public ThrowingExtension() {
            throw new IllegalStateException("the extension broke");
        }
    }

    /** JUnit fails these while it prepares them, before any extension is asked. */
    public static class FailsInPreparation {
        @Test
        void ok() {
        }

        @Test
        @ExtendWith(ThrowingExtension.class)
        void broken() {
        }

        @TestTemplate
        @ExtendWith(GoodAndBad.class)
        void template() {
        }
    }

    public static class GoodAndBad implements TestTemplateInvocationContextProvider {
        @Override
        public boolean supportsTestTemplate(ExtensionContext context) {
            return true;
        }

        @Override
        public Stream<TestTemplateInvocationContext> provideTestTemplateInvocationContexts(ExtensionContext context) {
            return Stream.of("good", "bad").map(name -> new TestTemplateInvocationContext() {
                @Override
                public String getDisplayName(int index) {
                    return name;
                }

                @Override
                public List<Extension> getAdditionalExtensions() {
                    if (name.equals("bad")) {
                        throw new IllegalStateException("no extensions for this one");
                    }
                    return List.of();
                }
            });
        }
    }
}
