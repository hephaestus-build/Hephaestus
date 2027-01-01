package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity.OutlinePersonSubjects.At;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlinePersonSubjectsTest extends BaseUnitTest {
    private static final long OUTLINE = 31L;
    private static final long GITHUB = 32L;
    private static final String ORIGIN = "https://wiki.example.com";

    @Mock
    private IdentityProviderLookup providers;

    @Mock
    private Outline sources;

    private OutlinePersonSubjects subjects;

    @BeforeEach
    void setUp() {
        subjects = new OutlinePersonSubjects(providers, sources);
    }

    @Test
    void shouldFindThePersonOnlyAtTheConnectionsOfTheirTeam() {
        outline();
        // The connection of a removed Outline counts too: its documents stay until the erasure.
        when(sources.at(Set.of(OUTLINE)))
                .thenReturn(List.of(source(21L, 7L, true, "team-a"), source(22L, 8L, false, "team-a"), other()));

        assertThat(subjects.of(person(new PersonIdentity(OUTLINE, "ada", "team-a"))))
                .containsExactly(new At(7L, 21L, "ada"), new At(8L, 22L, "ada"));
    }

    @Test
    void shouldFindAnIdentityWithoutATeamAtEachTeamOfItsServer() {
        outline();
        when(sources.at(Set.of(OUTLINE))).thenReturn(List.of(source(21L, 7L, true, "team-a"), other()));

        assertThat(subjects.of(person(new PersonIdentity(OUTLINE, "ada", null))))
                .containsExactly(new At(7L, 21L, "ada"), new At(9L, 23L, "ada"));
    }

    @Test
    void shouldAskForNoServerWithoutAnOutlineIdentity() {
        when(providers.findById(GITHUB))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        GITHUB, IdentityProviderType.GITHUB, "https://github.com")));
        when(sources.at(Set.of())).thenReturn(List.of());

        assertThat(subjects.of(person(new PersonIdentity(GITHUB, "42", null)))).isEmpty();
    }

    private void outline() {
        when(providers.findById(OUTLINE))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        OUTLINE, IdentityProviderType.OUTLINE, "HTTPS://WIKI.example.com:443/")));
    }

    private static Server other() {
        return source(23L, 9L, true, "team-b");
    }

    private static Server source(long id, long workspaceId, boolean active, String team) {
        return OutlineClientFixture.server(id, workspaceId, active, ORIGIN, ORIGIN, team);
    }

    private static PersonScope person(PersonIdentity identity) {
        return new PersonScope(null, List.of(identity), List.of());
    }
}
