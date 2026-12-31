package de.tum.cit.aet.hephaestus.work.evidence;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest.ReviewContribution;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/** The server's own check of a copy against the shipped source contract, for the tests of the adapters. */
public final class SourceAdmissions {

    /** What a review gets of {@code sections} of a change, or empty if the whole copy is refused. */
    public static Optional<List<Section>> ofChange(IntegrationKind tool, List<Section> sections) {
        var descriptor = new PullRequestItemDescriptor();
        var manifest = mock(SourceOperationManifest.class);
        when(manifest.kind()).thenReturn(tool);
        when(manifest.reviewContribution())
                .thenReturn(new ReviewContribution(Set.of(descriptor.kind()), Set.of(), Map.of()));
        when(manifest.reader(descriptor.kind())).thenReturn(Optional.of(mock(SourceOperationManifest.Reader.class)));
        var catalog = new ClasspathSourceCatalogRegistry(JsonMapper.builder().build()).current();
        return SourceOperation.declare(manifest, descriptor, false, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW, catalog)
                .orElseThrow()
                .admit(1, sections);
    }

    private SourceAdmissions() {}
}
