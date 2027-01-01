package de.tum.cit.aet.hephaestus.work.integrations.figma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.AwayException;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.work.evidence.ReviewDescriptors;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileRepository.Access;
import de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaFileRepository.Selected;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FigmaMetadataTest {
    private static final Address TITLE = new Address("figma.file", "9", "metadata", Optional.empty(), Optional.empty());
    private final FigmaFileRepository files = mock();
    private final ConnectionClients clients = mock();
    private final Selected file =
            new Selected("9", "abc123", "Checkout", "figma", "41", UUID.randomUUID(), true, "file:abc123");

    private PartReads<Access> reader(String purpose) {
        var source = new FigmaRead(files, clients, mock(), mock(), mock());
        var grants = mock(ItemReads.Grants.class);
        when(grants.check(any()))
                .thenReturn(new Reader(1, 2, 3, "https://www.figma.com", new ConnectionVersion(1, 1), Set.of()));
        return new PartReads<>(new FigmaIntegration().figma(source, files), grants, purpose);
    }

    @Test
    void everyOpenedFilePartHasItsOwnDeclaredSourceForFeedback() {
        var source = new FigmaRead(files, clients, mock(), mock(), mock());
        var descriptors = ReviewDescriptors.all();
        var fileKind = Objects.requireNonNull(source.kinds().get("figma.file"));
        for (var part : fileKind.parts().keySet()) {
            var expected = part.equals("content") ? "design.content" : "design.file." + part;
            assertThat(descriptors.openedSources("figma.file", part)).containsExactly(new SourceKind(expected));
        }
        assertThat(descriptors.openedSources("figma.file", "unknown")).isEmpty();
    }

    @Test
    void referencesUseOnlyLocalMetadataAndTheMembersCurrentSelection() {
        var view = reader("VIEW");
        when(files.item(any(), eq("9"))).thenReturn(Optional.of(file));
        assertThat(FigmaReferences.file(view, "9", TITLE)).isPresent();
        assertThat(view.metadata(TITLE.at("40"))).isEmpty();
        assertThat(view.metadata(new Address("figma.file", "9", "metadata", Optional.of("6:7"), Optional.empty())))
                .isEmpty();
        assertThat(view.metadata(new Address("figma.file", "9", "frame", Optional.empty(), Optional.empty())))
                .isEmpty();
        assertThat(reader("REVIEW").metadata(TITLE)).isEmpty();
        verifyNoInteractions(clients);
    }

    @Test
    void refusesTheWrongItemAndASelectionWithdrawnDuringTheRead() {
        var view = reader("VIEW");
        var other = new Selected("8", "other", "Other", "figma", "41", file.selection(), true, "file:other");
        when(files.item(any(), eq("9")))
                .thenReturn(Optional.of(file))
                .thenReturn(Optional.of(other))
                .thenReturn(Optional.of(file))
                .thenReturn(Optional.of(file))
                .thenReturn(Optional.empty());
        assertThat(view.metadata(TITLE)).isEmpty();
        assertThat(view.metadata(TITLE)).isEmpty();
        verifyNoInteractions(clients);
    }

    /**
     * A limit or a refused token says nothing about a comment. Only a session asks for comments again, so only they
     * report it.
     */
    @Test
    void onlyARefusalOfTheFileIsAnAnswerAboutAComment() {
        var source = new FigmaRead(files, clients, mock(), mock(), mock());
        when(files.item(any(), eq("9"))).thenReturn(Optional.of(file));
        when(clients.open(any(Receiver.class)))
                .thenThrow(
                        new ProviderReply.ThrottleException(Instant.EPOCH),
                        Failure.credential(),
                        new ExpiredCredentialException(),
                        new Failure(FigmaApi.Reason.REFUSED),
                        new ProviderReply.ThrottleException(Instant.EPOCH),
                        new ExpiredCredentialException());
        ItemReads.ItemAccess<Access> access = mock();
        when(access.parameters())
                .thenReturn(new Access(
                        new Reader(1, 2, 3, "https://www.figma.com", new ConnectionVersion(1, 1), Set.of()),
                        new Request("SHARED", Set.of())));
        var comment = new Address("figma.file", "9", "comments", Optional.of("101"), Optional.of("v1"));
        assertThatThrownBy(() -> source.open(access, comment)).isInstanceOf(AwayException.class);
        assertThatThrownBy(() -> source.open(access, comment)).isInstanceOf(AwayException.class);
        assertThatThrownBy(() -> source.open(access, comment)).isInstanceOf(AwayException.class);
        assertThat(source.open(access, comment)).isEqualTo(Gap.REFUSED);
        var pages = new Address("figma.file", "9", "pages", Optional.empty(), Optional.empty());
        assertThat(source.open(access, pages)).isEqualTo(Gap.UNAVAILABLE);
        assertThatThrownBy(() -> source.open(access, pages)).isInstanceOf(SecurityException.class);
    }
}
