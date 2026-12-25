package de.tum.cit.aet.hephaestus.testconfig;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestPlan;
import org.springframework.boot.test.context.SpringBootContextLoader;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.MergedContextConfiguration;

/**
 * Starts the application of the classes that name this loader at the beginning of a run, when every test waits for the
 * first application anyway. Spring holds the lock of its context cache while it starts an application, so a later start
 * would stop every other class that asks for its own. A run without such a class starts nothing here. JUnit registers
 * this through {@code META-INF/services}.
 */
public final class EarlyApplication extends SpringBootContextLoader implements TestExecutionListener {

    /** The starts that no class has asked for yet. */
    private static final Map<MergedContextConfiguration, FutureTask<ApplicationContext>> STARTS =
            new ConcurrentHashMap<>();

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        // Only the integration tier names this report, as for EarlyDatabase.
        if (System.getProperty(ProcessorTime.REPORT) == null) return;
        plan.getRoots().stream()
                .flatMap(root -> plan.getDescendants(root).stream())
                .flatMap(test -> test.getSource().stream())
                .filter(ClassSource.class::isInstance)
                .map(source -> ((ClassSource) source).getJavaClass())
                .filter(EarlyApplication::isLoaderOf)
                .findFirst()
                .ifPresent(this::start);
    }

    private static boolean isLoaderOf(Class<?> testClass) {
        var configuration = AnnotatedElementUtils.findMergedAnnotation(testClass, ContextConfiguration.class);
        return configuration != null && configuration.loader() == EarlyApplication.class;
    }

    /** The start is known before the first class asks for it, so no class starts the application again. */
    private void start(Class<?> testClass) {
        var application =
                BootstrapUtils.resolveTestContextBootstrapper(testClass).buildMergedContextConfiguration();
        var start = new FutureTask<>(() -> super.loadContext(application));
        STARTS.put(application, start);
        Thread.ofPlatform().name("early-application").daemon().start(start);
    }

    /** Hands over the early start once. Its failure reaches the class that asks, as if the start happened here. */
    @Override
    public ApplicationContext loadContext(MergedContextConfiguration application) throws Exception {
        var start = STARTS.remove(application);
        if (start == null) return super.loadContext(application);
        try {
            return start.get();
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        }
    }
}
