package de.tum.cit.aet.hephaestus.integration.outline.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipRoster;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class OutlineRosterIdentityResolverTest extends BaseUnitTest {
    @Test
    void creatorsAndEditorsResolveOnceOnTheirOwningServerAndTeamWithoutChangingMembershipControls() {
        var connections = mock(ConnectionService.class);
        var providers = mock(GitProviderRegistry.class);
        var people = mock(PeopleRegistry.class);
        var memberships = mock(MembershipRoster.class);
        var workspace = new Workspace();
        workspace.setId(7L);
        var connection = new Connection(
                workspace,
                IntegrationKind.OUTLINE,
                "team-a",
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of()));
        ReflectionTestUtils.setField(connection, "id", 21L);
        when(connections.findInWorkspace(7L, 21L)).thenReturn(Optional.of(connection));
        when(providers.resolveProviderId("OUTLINE", "https://wiki.example.com")).thenReturn(3L);
        when(people.ensureHuman(new PersonIdentity(3L, "creator", "team-a"), "Ada"))
                .thenReturn(new HumanAccount.Ensured(55L));
        when(people.ensureHuman(new PersonIdentity(3L, "editor", "team-a"), "Grace"))
                .thenReturn(new HumanAccount.Ensured(56L));
        var document = new OutlineDocument();
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Ada");
        document.setUpdatedBySubject("editor");
        document.setUpdatedByName("Grace");
        document.setCollaboratorSubjects(List.of("creator", "editor", "unknown-profile"));
        new OutlineRosterIdentityResolver(connections, providers, people, memberships, mock(PersonDataWriteFence.class))
                .recordAuthors(document);
        verify(memberships).ensureMember(7L, 55L);
        verify(memberships).ensureMember(7L, 56L);
        verify(people, never()).ensureHuman(new PersonIdentity(3L, "unknown-profile", "team-a"), "unknown-profile");
    }

    /** #5774 A8: the write holds the fence for every subject and strips exactly the refused ones. The words stay. */
    @Test
    void shouldStripOnlyTheRefusedPeopleAndKeepTheWordsWhenAWriteAdmitsADocument() {
        var connections = mock(ConnectionService.class);
        var providers = mock(GitProviderRegistry.class);
        var fence = mock(PersonDataWriteFence.class);
        var workspace = new Workspace();
        workspace.setId(7L);
        var connection = new Connection(
                workspace,
                IntegrationKind.OUTLINE,
                "team-a",
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of()));
        ReflectionTestUtils.setField(connection, "id", 21L);
        when(connections.findInWorkspace(7L, 21L)).thenReturn(Optional.of(connection));
        when(providers.resolveProviderId("OUTLINE", "https://wiki.example.com")).thenReturn(3L);
        // The editor is erased: the whole set is refused, and so is the editor alone.
        when(fence.holdForWrite(List.of(
                        new PersonIdentity(3L, "creator", "team-a"),
                        new PersonIdentity(3L, "editor", "team-a"),
                        new PersonIdentity(3L, "colleague", "team-a"))))
                .thenReturn(false);
        when(fence.holdForWrite(List.of(new PersonIdentity(3L, "editor", "team-a"))))
                .thenReturn(false);
        when(fence.holdForWrite(List.of(new PersonIdentity(3L, "creator", "team-a"))))
                .thenReturn(true);
        when(fence.holdForWrite(List.of(new PersonIdentity(3L, "colleague", "team-a"))))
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

        new OutlineRosterIdentityResolver(
                        connections, providers, mock(PeopleRegistry.class), mock(MembershipRoster.class), fence)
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
        var connections = mock(ConnectionService.class);
        var providers = mock(GitProviderRegistry.class);
        var fence = mock(PersonDataWriteFence.class);
        var workspace = new Workspace();
        workspace.setId(7L);
        var connection = new Connection(
                workspace,
                IntegrationKind.OUTLINE,
                "team-a",
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of()));
        ReflectionTestUtils.setField(connection, "id", 21L);
        when(connections.findInWorkspace(7L, 21L)).thenReturn(Optional.of(connection));
        when(providers.resolveProviderId("OUTLINE", "https://wiki.example.com")).thenReturn(3L);
        when(fence.holdForWrite(List.of(
                        new PersonIdentity(3L, "creator", "team-a"), new PersonIdentity(3L, "colleague", "team-a"))))
                .thenReturn(true);
        var document = new OutlineDocument();
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setTitle("Release guide");
        document.setBodyMarkdown("Tag, then publish.");
        document.setCreatedBySubject("creator");
        document.setCollaboratorSubjects(List.of("colleague"));

        new OutlineRosterIdentityResolver(
                        connections, providers, mock(PeopleRegistry.class), mock(MembershipRoster.class), fence)
                .admitAuthors(document);

        assertThat(document.getCreatedBySubject()).isEqualTo("creator");
        assertThat(document.getCollaboratorSubjects()).containsExactly("colleague");
        assertThat(document.getTitle()).isEqualTo("Release guide");
        assertThat(document.getBodyMarkdown()).isEqualTo("Tag, then publish.");
    }
}
