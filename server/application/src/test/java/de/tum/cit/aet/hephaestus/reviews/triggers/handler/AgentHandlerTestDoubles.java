package de.tum.cit.aet.hephaestus.reviews.triggers.handler;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountPreferencesQuery;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class AgentHandlerTestDoubles {
    @Bean
    @Primary
    AccountPreferencesQuery testAccountPreferencesQuery() {
        return mock(AccountPreferencesQuery.class);
    }
}
