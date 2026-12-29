package de.tum.cit.aet.hephaestus.work.provider.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.item.DocumentReferences;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DocumentEvidenceTest {
    private final Outline servers = mock();
    private final OutlineDocumentPermission access = mock();
    private final OutlineDocumentRepository documents = mock();
    private final DocumentReferences references = mock();
    private final DocumentEvidence reader = new DocumentEvidence(servers, access, documents, mock(), references);
    private static final String BODY = "# Root\n## Old\n### Child\n## Now\n~~~\n# Ignored\n~~~\nTarget\n";
    private final Server server =
            OutlineClientFixture.server(3, 1, true, "https://docs.example.org", "https://docs.example.org", "team");
    private final EvidenceReader.Request request = new EvidenceReader.Request(
            new ItemRef(1, 2, DocumentEvents.DOCUMENT, 4L, null, null),
            5,
            DocumentEvents.version("Title", "hash", false, "a").value(),
            null,
            Map.of(),
            new EvidenceReader.Citation(
                    DocumentContentSource.SOURCE,
                    "context/document.md",
                    null,
                    null,
                    8,
                    8,
                    "Target",
                    CanonicalDigest.sha256Hex(BODY)),
            false);

    @Test
    void shouldRequireTheWritersTheServerAndTheCollection() {
        when(documents.findAccess(1, 4))
                .thenReturn(Optional.of(new OutlineDocumentAccess(1, 4, 3, "a", null, null, null)));
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(access.permits(1, 4)).thenReturn(true);
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(servers.recorded(1, 3))
                .thenReturn(
                        Optional.of(OutlineClientFixture.server(3, 9, true, "https://other.example.org", null, null)));
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(servers.recorded(1, 3)).thenReturn(Optional.of(server));
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(references.references(1, 5, List.of(request.item())))
                .thenReturn(
                        Map.of(2L, new ProviderReference.Origin("3", "tool", "Tool", null).tool("Document", false)));
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(documents.findPassage(1, 4, server, 0))
                .thenReturn(Optional.of(
                        new OutlineDocumentRepository.Passage("6", "Docs", "Title", "hash", "a", false, BODY)));
        assertThat(reader.read(request)).isInstanceOfSatisfying(EvidencePiece.Passage.class, p -> {
            assertThat(p.headings()).containsExactly("Root", "Now");
            assertThat(p.text()).contains("Target").doesNotContain("Old");
        });
        when(access.permits(1, 4)).thenReturn(false);
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldWithholdChangedDocumentsAndKeepOnlyTheQuoteForAnUnchangedEvictedBody() {
        when(access.permits(1, 4)).thenReturn(true);
        when(documents.findAccess(1, 4))
                .thenReturn(Optional.of(new OutlineDocumentAccess(1, 4, 3, "a", null, null, null)));
        when(servers.recorded(1, 3)).thenReturn(Optional.of(server));
        when(references.references(1, 5, List.of(request.item())))
                .thenReturn(
                        Map.of(2L, new ProviderReference.Origin("3", "tool", "Tool", null).tool("Document", false)));
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        when(documents.findPassage(1, 4, server, 0))
                .thenReturn(Optional.of(
                        new OutlineDocumentRepository.Passage("6", "Docs", "Title", "new", "a", false, "new text")))
                .thenReturn(Optional.of(
                        new OutlineDocumentRepository.Passage("6", "Docs", "Title", "hash", "a", false, null)));
        assertThat(reader.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        assertThat(reader.read(request)).isInstanceOf(EvidencePiece.Quote.class);
    }
}
