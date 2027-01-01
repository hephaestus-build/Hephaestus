package de.tum.cit.aet.hephaestus.context.entities.items.scm.events;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class EventContextTest extends BaseUnitTest {
    @Test
    void shouldUseTheSuppliedSyncTimeAndProviderIdentity() {
        var at = Instant.parse("2026-10-14T12:00:00Z");
        var repository = new RepositoryRef(1L, "owner/project", "main");
        var event = EventContext.forSync(2L, repository, IdentityProviderType.GITLAB, at);
        assertThat(event.occurredAt()).isEqualTo(at);
        assertThat(event.repository()).isEqualTo(repository);
        assertThat(event.providerType()).isEqualTo(IdentityProviderType.GITLAB);
        assertThat(event.source()).isEqualTo(DataSource.GRAPHQL_SYNC);
    }
}
