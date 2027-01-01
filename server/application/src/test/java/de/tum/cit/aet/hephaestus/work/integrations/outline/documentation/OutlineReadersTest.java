package de.tum.cit.aet.hephaestus.work.integrations.outline.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineReadersTest {
    private static final String URL = "https://wiki.example.com";
    private final AccountIdentityQuery identities = mock();
    private final GitProviderRegistry providers = mock();
    private final MembershipPageQuery members = mock();
    private final Removals removals = mock();
    private final Outline sources = mock();
    private final PersonAiChoices choices = mock();
    private final OutlineDocumentRepository documents = mock();
    private final OutlineReaders viewers = new OutlineReaders(
            identities,
            providers,
            members,
            removals,
            new OutlineOriginPolicy(Set.of(URL)),
            Clock.systemUTC(),
            sources,
            choices,
            documents);
    private final Connection connection = new Connection(1, 2, "outline", "team");
    private final Outline.Server server = new Outline.Server(connection, true, URL, URL, null);

    @Test
    void shouldRequireTheExactActiveOwnerAndCurrentGrant() {
        var access = new Outline.Access(new Connection.Grant(connection, 11, 12), "team", URL);
        when(sources.access(1, access.connectionId())).thenReturn(Optional.of(access));
        when(sources.accepts(access, Outline.Check.CURRENT)).thenReturn(true);
        when(members.isCurrentMember(1, 7)).thenReturn(true);
        when(providers.findProviderId("OUTLINE", URL)).thenReturn(Optional.of(3L));
        when(identities.activeLinksForAccount(7L))
                .thenReturn(List.of(
                        new AccountIdentityQuery.IdentityView(1L, 3L, "owner", "team"),
                        new AccountIdentityQuery.IdentityView(2L, 4L, "peer", "team"),
                        new AccountIdentityQuery.IdentityView(3L, 3L, "other", "different")));
        when(identities.resolveActiveAccountIds(3L, List.of("owner"), "team")).thenReturn(Map.of("owner", 8L));
        assertThat(viewers.viewer(1, 7, server)).isEmpty();
        when(identities.resolveActiveAccountIds(3L, List.of("owner"), "team")).thenReturn(Map.of("owner", 7L));
        var viewer = viewers.viewer(1, 7, server).orElseThrow();
        assertThat(viewer.subjects()).containsExactly("owner");
        assertThat(viewer.credential()).isEqualTo(12);
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of(7L));
        assertThat(viewers.viewer(1, 7, server)).isEmpty();
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of());
        when(sources.accepts(access, Outline.Check.CURRENT)).thenReturn(false);
        assertThat(viewers.viewer(1, 7, server)).isEmpty();
    }

    @Test
    void shouldCheckAllDistinctWritersOnceAndDropOnlyUnprovenDocuments() {
        var ids = List.of(4L, 5L, 6L);
        when(documents.writers(1, 2, ids))
                .thenReturn(List.of(
                        new OutlineDocumentAccess(1, 4, 2, "author", "editor", new String[0], null),
                        new OutlineDocumentAccess(1, 5, 2, "author", null, new String[0], null)));
        var author = new PersonCopyIdentity("OUTLINE", URL, "author", "team");
        var editor = new PersonCopyIdentity("OUTLINE", URL, "editor", "team");
        when(choices.permittedWriters(Set.of(author, editor))).thenReturn(Set.of(author));
        assertThat(viewers.permitted(server, ids)).containsExactly(5L);
        verify(choices).permittedWriters(Set.of(author, editor));
    }
}
