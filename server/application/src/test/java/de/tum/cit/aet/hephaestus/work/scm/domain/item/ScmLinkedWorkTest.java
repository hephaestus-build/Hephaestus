package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredSources.Closing;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Preview;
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
        var items = mock(ScmItemRows.class);
        var stored = mock(StoredWorkReader.class);
        var references = mock(ScmItemReferences.class);
        var access = mock(ScmItemAccess.class);
        var linked = new ScmLinkedWork(items, access, stored, references);
        var pull = ScmItemEvents.PULL_REQUEST;
        var issue = ScmItemEvents.ISSUE;
        var root = new ItemRef(1, 11, pull, 7L);
        when(access.selectedRow(root)).thenReturn(Optional.of(40L));
        var ref = visible(pull, 40, 7);
        var current = new Preview(ref, null, "sha");
        var wrongSource = new Preview(visible(issue, 41, 8), null, null);
        var peer = new Preview(visible(issue, 42, 7), null, null);
        var repository = ScmItemRowFixtures.repository(1, 3, 30, IntegrationKind.GITHUB.name(), 7);
        when(stored.closings(List.of(40L))).thenReturn(List.of(new Closing(40, 41), new Closing(40, 42)));
        when(items.ofWork(1, List.of(40L, 41L, 42L)))
                .thenReturn(List.of(
                        ScmItemRowFixtures.work(repository, 11, pull, 40),
                        ScmItemRowFixtures.work(repository, 13, issue, 42),
                        ScmItemRowFixtures.work(repository, 14, issue, 41)));
        // The newest item comes first, so the withheld one does not use up the limit.
        var ids = List.of(11L, 14L, 13L);
        when(references.readIds(1, 9, ids, true))
                .thenReturn(Map.of(11L, current, 14L, wrongSource))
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
