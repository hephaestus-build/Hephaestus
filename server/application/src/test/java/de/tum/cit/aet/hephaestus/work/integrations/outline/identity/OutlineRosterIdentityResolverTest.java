package de.tum.cit.aet.hephaestus.work.integrations.outline.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OutlineRosterIdentityResolverTest extends BaseUnitTest {
    @Test
    void creatorsAndEditorsResolveOnceOnTheirOwningServerAndTeamWithoutChangingMembershipControls() {
        var connections = mock(Outline.class);
        var providers = mock(GitProviderRegistry.class);
        var memberships = mock(MembershipRoster.class);
        String url = "https://wiki.example.com";
        var connection = OutlineClientFixture.server(21L, 7L, true, url, url, "team-a");
        when(connections.recorded(7L, 21L)).thenReturn(Optional.of(connection));
        when(providers.resolveProviderId("OUTLINE", "https://wiki.example.com")).thenReturn(3L);
        var document = new OutlineDocument();
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Ada");
        document.setUpdatedBySubject("editor");
        document.setUpdatedByName("Grace");
        document.setCollaboratorSubjects(List.of("creator", "editor", "unknown-profile"));
        new OutlineRosterIdentityResolver(connections, providers, memberships, mock(Removals.class))
                .recordAuthors(document);
        // Both authors in one call, and no collaborator without a known profile.
        verify(memberships)
                .admitMembers(
                        7L,
                        Map.of(
                                new PersonIdentity(3L, "creator", "team-a"), "Ada",
                                new PersonIdentity(3L, "editor", "team-a"), "Grace"));
    }

    /** #5774 A8: the write holds the fence for every subject and strips exactly the refused ones. The words stay. */
    @Test
    void shouldStripOnlyTheRefusedPeopleAndKeepTheWordsWhenAWriteAdmitsADocument() {
        var connections = mock(Outline.class);
        var providers = mock(GitProviderRegistry.class);
        var removals = mock(Removals.class);
        String url = "https://wiki.example.com";
        var connection = OutlineClientFixture.server(21L, 7L, true, url, url, "team-a");
        when(connections.recorded(7L, 21L)).thenReturn(Optional.of(connection));
        when(providers.resolveProviderId("OUTLINE", "https://wiki.example.com")).thenReturn(3L);
        // The editor is erased: the whole set is refused, and so is the editor alone.
        when(removals.holdForWrite(List.of(
                        new PersonIdentity(3L, "creator", "team-a"),
                        new PersonIdentity(3L, "editor", "team-a"),
                        new PersonIdentity(3L, "colleague", "team-a"))))
                .thenReturn(false);
        when(removals.holdForWrite(List.of(new PersonIdentity(3L, "editor", "team-a"))))
                .thenReturn(false);
        when(removals.holdForWrite(List.of(new PersonIdentity(3L, "creator", "team-a"))))
                .thenReturn(true);
        when(removals.holdForWrite(List.of(new PersonIdentity(3L, "colleague", "team-a"))))
                .thenReturn(true);
        var document = new OutlineDocument();
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setTitle("Release guide");
        document.setSlug("release-guide");
        document.setBodyMarkdown("Tag, then publish.");
        document.setContentHash("hash");
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Ada");
        document.setUpdatedBySubject("editor");
        document.setUpdatedByName("Grace");
        document.setCollaboratorSubjects(List.of("editor", "colleague"));

        new OutlineRosterIdentityResolver(connections, providers, mock(MembershipRoster.class), removals)
                .admitAuthors(document);

        assertThat(document.getCreatedBySubject()).isEqualTo("creator");
        assertThat(document.getUpdatedBySubject()).isNull();
        assertThat(document.getUpdatedByName()).isNull();
        assertThat(document.getCollaboratorSubjects()).containsExactly("colleague");
        // The document is the team's: only the refused person's fields go, and the words stay.
        assertThat(document.getTitle()).isEqualTo("Release guide");
        assertThat(document.getSlug()).isEqualTo("release-guide");
        assertThat(document.getBodyMarkdown()).isEqualTo("Tag, then publish.");
        assertThat(document.getContentHash()).isEqualTo("hash");
    }

    /** A5: a document whose people are all admitted is written as it came. */
    @Test
    void shouldKeepADocumentWhosePeopleAreAllAdmitted() {
        var connections = mock(Outline.class);
        var providers = mock(GitProviderRegistry.class);
        var removals = mock(Removals.class);
        String url = "https://wiki.example.com";
        var connection = OutlineClientFixture.server(21L, 7L, true, url, url, "team-a");
        when(connections.recorded(7L, 21L)).thenReturn(Optional.of(connection));
        when(providers.resolveProviderId("OUTLINE", "https://wiki.example.com")).thenReturn(3L);
        when(removals.holdForWrite(List.of(
                        new PersonIdentity(3L, "creator", "team-a"), new PersonIdentity(3L, "colleague", "team-a"))))
                .thenReturn(true);
        var document = new OutlineDocument();
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setTitle("Release guide");
        document.setBodyMarkdown("Tag, then publish.");
        document.setCreatedBySubject("creator");
        document.setCollaboratorSubjects(List.of("colleague"));

        new OutlineRosterIdentityResolver(connections, providers, mock(MembershipRoster.class), removals)
                .admitAuthors(document);

        assertThat(document.getCreatedBySubject()).isEqualTo("creator");
        assertThat(document.getCollaboratorSubjects()).containsExactly("colleague");
        assertThat(document.getTitle()).isEqualTo("Release guide");
        assertThat(document.getBodyMarkdown()).isEqualTo("Tag, then publish.");
    }
}
