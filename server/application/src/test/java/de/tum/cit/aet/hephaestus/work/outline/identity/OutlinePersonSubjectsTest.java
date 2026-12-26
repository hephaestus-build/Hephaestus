package de.tum.cit.aet.hephaestus.work.outline.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.identity.OutlinePersonSubjects.At;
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
    private DocumentHistory sources;

    private OutlinePersonSubjects subjects;

    @BeforeEach
    void setUp() {
        subjects = new OutlinePersonSubjects(providers, sources);
    }

    @Test
    void shouldFindThePersonOnlyAtTheConnectionsOfTheirTeam() {
        outline();
        // The connection of a removed Outline counts too: its documents stay until the erasure.
        when(sources.findAt(Set.of(ORIGIN)))
                .thenReturn(List.of(source(21L, 7L, true, "team-a"), source(22L, 8L, false, "team-a"), other()));

        assertThat(subjects.of(person(new PersonIdentity(OUTLINE, "ada", "team-a"))))
                .containsExactly(new At(7L, 21L, ORIGIN, "team-a", "ada"), new At(8L, 22L, ORIGIN, "team-a", "ada"));
    }

    @Test
    void shouldFindAnIdentityWithoutATeamAtEachTeamOfItsServer() {
        outline();
        when(sources.findAt(Set.of(ORIGIN))).thenReturn(List.of(source(21L, 7L, true, "team-a"), other()));

        assertThat(subjects.of(person(new PersonIdentity(OUTLINE, "ada", null))))
                .containsExactly(new At(7L, 21L, ORIGIN, "team-a", "ada"), new At(9L, 23L, ORIGIN, "team-b", "ada"));
    }

    @Test
    void shouldAskForNoServerWithoutAnOutlineIdentity() {
        when(providers.findById(GITHUB))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        GITHUB, IdentityProviderType.GITHUB, "https://github.com")));
        when(sources.findAt(Set.of())).thenReturn(List.of());

        assertThat(subjects.of(person(new PersonIdentity(GITHUB, "42", null)))).isEmpty();
    }

    private void outline() {
        when(providers.findById(OUTLINE))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        OUTLINE, IdentityProviderType.OUTLINE, "HTTPS://WIKI.example.com:443/")));
    }

    private static DocumentServer other() {
        return source(23L, 9L, true, "team-b");
    }

    private static DocumentServer source(long id, long workspaceId, boolean active, String team) {
        return new DocumentServer(id, workspaceId, active, ORIGIN, ORIGIN, team);
    }

    private static PersonScope person(PersonIdentity identity) {
        return new PersonScope(null, List.of(identity), List.of());
    }
}
