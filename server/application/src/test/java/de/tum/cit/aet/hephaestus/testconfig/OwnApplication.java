package de.tum.cit.aet.hephaestus.testconfig;

import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.SmartContextLoader;

/**
 * Starts an application for a class that proves something about a start. Spring keeps the application of a test class in
 * a cache, and it holds the lock of that cache while it starts one: every other test then waits for its own application
 * too. An application of this class starts beside them, and its test closes it.
 */
public final class OwnApplication {

    private OwnApplication() {}

    /** Starts what the annotations of Spring's tests on {@code declaration} describe. No test may extend that class. */
    public static ConfigurableApplicationContext start(Class<?> declaration) {
        var application =
                BootstrapUtils.resolveTestContextBootstrapper(declaration).buildMergedContextConfiguration();
        try {
            return (ConfigurableApplicationContext)
                    ((SmartContextLoader) application.getContextLoader()).loadContext(application);
        } catch (Exception failure) {
            throw new IllegalStateException("The application of " + declaration.getName() + " did not start", failure);
        }
    }
}
