package de.tum.cit.aet.hephaestus.context.evidence;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest.ReviewContribution;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** The server's own check of a copy against the shipped source contract, for the tests of the adapters. */
public final class SourceAdmissions {

    /** What a review gets of {@code sections} of a change, or empty if the whole copy is refused. */
    public static Optional<List<Section>> ofChange(ItemKind kind, List<Section> sections) {
        var descriptor = ReviewDescriptors.all().require(kind);
        var tool = IntegrationKind.fromName(Objects.requireNonNull(kind.sourceTool()));
        var manifest = mock(SourceOperationManifest.class);
        when(manifest.kind()).thenReturn(tool);
        when(manifest.reviewContribution())
                .thenReturn(new ReviewContribution(Set.of(descriptor.kind()), Set.of(), Map.of()));
        when(manifest.reader(descriptor.kind())).thenReturn(Optional.of(mock(SourceOperationManifest.Reader.class)));
        return SourceOperation.declare(manifest, descriptor, false, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                .orElseThrow()
                .admit(1, sections);
    }

    private SourceAdmissions() {}
}
