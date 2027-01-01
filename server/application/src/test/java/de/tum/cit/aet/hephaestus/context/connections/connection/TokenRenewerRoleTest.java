package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("unit")
class TokenRenewerRoleTest {
    @Test
    void shouldNotRequireTheServerLeaseProviderWhenTheServerRoleIsOff() {
        new ApplicationContextRunner()
                .withPropertyValues("hephaestus.runtime.server.enabled=false")
                .withUserConfiguration(TokenRenewer.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(TokenRenewer.class);
                });
    }
}
