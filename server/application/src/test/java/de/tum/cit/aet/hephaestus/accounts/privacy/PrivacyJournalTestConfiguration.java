package de.tum.cit.aet.hephaestus.accounts.privacy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** Loads the production journal in a test context that does not scan the privacy package. */
@TestConfiguration(proxyBeanMethods = false)
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({DatabasePrivacyJournal.class, PrivacyJournalShipping.class})
public class PrivacyJournalTestConfiguration {

    @Bean
    SimpleMeterRegistry privacyJournalMeterRegistry() {
        return new SimpleMeterRegistry();
    }
}
