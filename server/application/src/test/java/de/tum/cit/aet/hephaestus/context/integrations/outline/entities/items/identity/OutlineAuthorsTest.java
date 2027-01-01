package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OutlineAuthorsTest extends BaseUnitTest {
    /** #5774 A8: the write holds the fence for every subject and strips exactly the refused ones. The words stay. */
    @Test
    void shouldStripOnlyTheRefusedPeopleAndKeepTheWordsWhenAWriteAdmitsADocument() {
        var connections = mock(Outline.class);
        var removals = mock(Removals.class);
        String url = "https://wiki.example.com";
        var connection = OutlineClientFixture.server(21L, 7L, true, url, url, "team-a");
        when(connections.recorded(7L, 21L)).thenReturn(Optional.of(connection));
        // The editor is erased: the whole set is refused, and so is the editor alone.
        when(removals.holdForWrite(List.of(
                        new PersonIdentity(31L, "creator", "team-a"),
                        new PersonIdentity(31L, "editor", "team-a"),
                        new PersonIdentity(31L, "colleague", "team-a"))))
                .thenReturn(false);
        when(removals.holdForWrite(List.of(new PersonIdentity(31L, "editor", "team-a"))))
                .thenReturn(false);
        when(removals.holdForWrite(List.of(new PersonIdentity(31L, "creator", "team-a"))))
                .thenReturn(true);
        when(removals.holdForWrite(List.of(new PersonIdentity(31L, "colleague", "team-a"))))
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

        new OutlineAuthors(connections, removals).admitAuthors(document);

        assertThat(document.getCreatedBySubject()).isEqualTo("creator");
        assertThat(document.getUpdatedBySubject()).isNull();
        assertThat(document.getUpdatedByName()).isNull();
        assertThat(document.getCollaboratorSubjects()).containsExactlyInAnyOrder("colleague");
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
        var removals = mock(Removals.class);
        String url = "https://wiki.example.com";
        var connection = OutlineClientFixture.server(21L, 7L, true, url, url, "team-a");
        when(connections.recorded(7L, 21L)).thenReturn(Optional.of(connection));
        when(removals.holdForWrite(List.of(
                        new PersonIdentity(31L, "creator", "team-a"), new PersonIdentity(31L, "colleague", "team-a"))))
                .thenReturn(true);
        var document = new OutlineDocument();
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setTitle("Release guide");
        document.setBodyMarkdown("Tag, then publish.");
        document.setCreatedBySubject("creator");
        document.setCollaboratorSubjects(List.of("colleague"));

        new OutlineAuthors(connections, removals).admitAuthors(document);

        assertThat(document.getCreatedBySubject()).isEqualTo("creator");
        assertThat(document.getCollaboratorSubjects()).containsExactlyInAnyOrder("colleague");
        assertThat(document.getTitle()).isEqualTo("Release guide");
        assertThat(document.getBodyMarkdown()).isEqualTo("Tag, then publish.");
    }
}
