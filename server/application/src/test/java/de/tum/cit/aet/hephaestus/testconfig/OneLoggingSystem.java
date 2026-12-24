package de.tum.cit.aet.hephaestus.testconfig;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.logging.LogFile;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.logback.LogbackLoggingSystem;

/**
 * The logging of a test process, which one of its applications configures for all of them. Spring Boot expects one
 * application in a process: when one closes, it would forget the configuration, and the next application that starts
 * would silence every logger, detach every appender and configure them again, while a test beside it reads its log. When
 * two start beside each other, both would configure the one context of Logback, and each would take the environment away
 * from the other.
 */
public final class OneLoggingSystem extends LogbackLoggingSystem {

    /** Spring Boot makes an instance for each application, so the lock belongs to the process. */
    private static final Object CONFIGURING = new Object();

    /** Spring Boot calls this constructor. */
    public OneLoggingSystem(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public void beforeInitialize() {
        synchronized (CONFIGURING) {
            super.beforeInitialize();
        }
    }

    /** The first application configures the logging. Each later one finds it configured and changes nothing. */
    @Override
    public void initialize(
            LoggingInitializationContext context, @Nullable String configLocation, @Nullable LogFile logFile) {
        synchronized (CONFIGURING) {
            super.initialize(context, configLocation, logFile);
        }
    }

    @Override
    public void cleanUp() {
        // Another application of this process still writes its log.
    }
}
