package de.tum.cit.aet.hephaestus.testconfig;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * Migrates the database of the integration tier while JUnit looks for the tests and Spring scans for the first server.
 * No test runs in that time, so the processors are free. What needs the database earlier waits for it, and a test that
 * runs without this start asks for the same database itself. JUnit registers this through {@code META-INF/services}.
 */
public final class EarlyDatabase implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        // Only the integration tier names this report, and only its tests share the default database.
        if (System.getProperty(ProcessorTime.REPORT) == null) return;
        Thread.ofPlatform().name("early-database").daemon().start(PostgreSQLTestContainer::migratedApplication);
    }
}
