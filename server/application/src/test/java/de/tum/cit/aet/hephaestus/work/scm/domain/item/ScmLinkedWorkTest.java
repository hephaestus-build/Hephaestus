package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.ClosingLink;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Preview;
import java.util.List;
import java.util.Map;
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
        var query = mock(ScmItemQueryRepository.class);
        var references = mock(ScmItemReferences.class);
        var linked = new ScmLinkedWork(query, references);
        var pull = ScmItemEvents.PULL_REQUEST;
        var issue = ScmItemEvents.ISSUE;
        var root = new ItemRef(1, 11, pull, 40L, 3L, null, 7L, IntegrationKind.GITHUB.name());
        var ref = visible(pull, 40, 7);
        var current = new Preview(ref, null, "sha");
        var wrongSource = new Preview(visible(issue, 41, 8), null, null);
        var peer = new Preview(visible(issue, 42, 7), null, null);
        when(query.closingLinks(1, new Long[] {40L}, pull.value(), issue.value()))
                .thenReturn(List.of(new ClosingLink(11, 40, 12L), new ClosingLink(11, 40, 13L)));
        var ids = List.of(11L, 12L, 13L);
        when(references.readIds(1, 9, ids, true))
                .thenReturn(Map.of(11L, current, 12L, wrongSource))
                .thenReturn(Map.of(11L, current))
                .thenReturn(Map.of(11L, current, 13L, peer))
                .thenReturn(Map.of(13L, peer));
        Map<Long, ProviderReference> work = Map.of(40L, ref);
        assertThat(linked.resolve(1, 9, work)).containsEntry(40L, new ScmLinkedWork.Resolved(11, false));
        verify(references).readIds(1, 9, ids, true);
        assertThat(linked.related(root, 9, ref, "sha", 10)).isEmpty();
        assertThat(linked.related(root, 9, ref, "sha", 1))
                .singleElement()
                .satisfies(edge -> assertThat(edge.item().id()).isEqualTo("13"));
        assertThat(linked.resolve(1, 9, work)).isEmpty();
    }
}
