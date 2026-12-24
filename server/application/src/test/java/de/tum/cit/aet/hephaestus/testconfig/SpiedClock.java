package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockReset;

/**
 * The clock of the application for a test that sets the time of one read. The JDK's clock is a final class, so
 * {@code @MockitoSpyBean} cannot stand in for it.
 */
public final class SpiedClock {
    /** The name of {@link #systemTime} for {@link TestBean#methodName}. */
    public static final String SYSTEM_TIME = "de.tum.cit.aet.hephaestus.testconfig.SpiedClock#systemTime";

    private SpiedClock() {}

    /** Shows the time of the system. As with a spy bean, Spring takes back what a test set when that test ends. */
    public static Clock systemTime() {
        return mock(Clock.class, MockReset.after().defaultAnswer(delegatesTo(Clock.systemUTC())));
    }
}
