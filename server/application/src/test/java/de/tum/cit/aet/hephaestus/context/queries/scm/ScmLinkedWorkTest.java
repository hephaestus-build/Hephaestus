package de.tum.cit.aet.hephaestus.context.queries.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Preview;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ScmLinkedWorkTest extends BaseUnitTest {
    private static ProviderReference.Visible visible(ItemKind kind, long id, long source) {
        return new ProviderReference.Visible(
                "AVAILABLE",
                Long.toString(id),
                kind.value(),
                ProviderReference.Origin.connection(source, IntegrationKind.GITHUB, "https://code.example"),
                new ProviderReference.Noun("item", "items"),
                null,
                "Visible",
                null,
                null,
                null,
                null,
                null,
                null);
    }

    @Test
    void shouldWithholdTheEdgeAndItsFlagWhenOnlyTheRootIsAdmitted() {
        var items = mock(ScmItemQueryRepository.class);
        var access = mock(ScmItemAccess.class);
        var references = mock(ScmItemReferences.class);
        var linked = new ScmLinkedWork(items, access, references);
        var pull = ScmItemEvents.PULL_REQUEST;
        var issue = ScmItemEvents.ISSUE;
        var root = new ItemRef(1, 11, pull, 7L);
        var ref = visible(pull, 40, 7);
        var current = new Preview(ref, null, "sha");
        var wrongSource = new Preview(visible(issue, 41, 8), null, null);
        var peer = new Preview(visible(issue, 42, 7), null, null);
        when(access.selectedRow(root)).thenReturn(Optional.of(40L));
        when(items.closingLinks(1, List.of(40L)))
                .thenReturn(List.of(
                        new ScmItemQueryRepository.ClosingLink(11, 40, 14L),
                        new ScmItemQueryRepository.ClosingLink(11, 40, 13L)));
        // The newest item comes first, so the withheld one does not use up the limit.
        var ids = List.of(11L, 14L, 13L);
        when(references.currentPreviews(1, 9, ids))
                .thenReturn(Map.of(11L, current, 14L, wrongSource))
                .thenReturn(Map.of(11L, current))
                .thenReturn(Map.of(11L, current, 13L, peer))
                .thenReturn(Map.of(13L, peer));
        Map<Long, ProviderReference> work = Map.of(40L, ref);
        assertThat(linked.resolve(1, 9, work)).containsEntry(40L, new ScmLinkedWork.Resolved(11, false));
        verify(references).currentPreviews(1, 9, ids);
        assertThat(linked.related(root, 9, ref, "sha", 10)).isEmpty();
        assertThat(linked.related(root, 9, ref, "sha", 1))
                .singleElement()
                .satisfies(edge -> assertThat(edge.item().id()).isEqualTo("13"));
        assertThat(linked.resolve(1, 9, work)).isEmpty();
    }
}
