package de.tum.cit.aet.hephaestus.work.outline.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlineDocumentSelectorTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private OutlineDocumentRepository documentRepository;

    @Mock
    private DocumentServers sources;

    private OutlineDocumentSelector selector;

    @BeforeEach
    void setUp() {
        selector = new OutlineDocumentSelector(documentRepository, sources);
    }

    @Test
    void blankOrNullQueryShortCircuitsWithoutTouchingTheRepository() {
        assertThat(selector.select(WORKSPACE_ID, null, 10)).isEmpty();
        assertThat(selector.select(WORKSPACE_ID, "   ", 10)).isEmpty();
        verifyNoInteractions(documentRepository);
    }

    @Test
    void nonPositiveLimitShortCircuitsWithoutTouchingTheRepository() {
        assertThat(selector.select(WORKSPACE_ID, "deploy OR rollback", 0)).isEmpty();
        verifyNoInteractions(documentRepository);
    }

    @Test
    void delegatesTrimmedQueryAndClampsTheLimit() {
        OutlineDocument hit = new OutlineDocument();
        var source = new DocumentServer(
                7L, WORKSPACE_ID, true, "https://wiki.example.com", "https://wiki.example.com", "team");
        when(sources.findActive(WORKSPACE_ID)).thenReturn(List.of(source));
        when(documentRepository.searchByRelevance(
                        WORKSPACE_ID, source, "deploy OR rollback", OutlineDocumentSelector.MAX_LIMIT))
                .thenReturn(List.of(hit));

        List<OutlineDocument> result = selector.select(WORKSPACE_ID, "  deploy OR rollback  ", 500);

        assertThat(result).containsExactly(hit);
    }

    @Test
    void shouldReadNoDocumentWithoutAConnectedOutline() {
        when(sources.findActive(WORKSPACE_ID)).thenReturn(List.of());

        assertThat(selector.select(WORKSPACE_ID, "deploy OR rollback", 10)).isEmpty();
        verifyNoInteractions(documentRepository);
    }
}
