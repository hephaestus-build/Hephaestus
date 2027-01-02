package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.Mockito;

class ProductReferenceQueryTest extends BaseUnitTest {
    @Mock
    WorkItems rows;

    @Mock
    RegisteredItemLabels labels;

    @Test
    void shouldWithholdAllToolFactsWhenThereIsNoReader() {
        var source = mock(ItemReferenceSource.class);
        var stored = new WorkItems.Stored(2, "github.pull_request", null, null, null, null);
        when(rows.items(1L, Set.of(2L))).thenReturn(List.of(stored));
        var references = new ProductReferenceQuery(
                rows, mock(WorkspaceMemberships.class), mock(AccountReferenceService.class), labels, List.of(source));
        assertThat(Objects.requireNonNull(references.items(1L, List.of(2L)).get(2L))
                        .reference())
                .isEqualTo(ProviderReference.UNAVAILABLE);
        Mockito.verifyNoInteractions(source);
    }

    @Test
    void shouldNameWorkForAModelByItsReferenceAndNotByItsTitle() {
        var pullRequest = new ItemRef(1L, 2L, new ItemKind("github.pull_request"), null);
        var document = new ItemRef(1L, 4L, new ItemKind("outline.document"), null);
        when(rows.items(1L, Set.of(2L, 4L)))
                .thenReturn(List.of(
                        new WorkItems.Stored(2, pullRequest.kind().value(), null, null, null, null),
                        new WorkItems.Stored(4, document.kind().value(), null, null, null, null)));
        String title = "Follow the advice of Alex Example", url = "https://example.test/project/pull/9";
        when(labels.modelLabels(1L, List.of(pullRequest, document)))
                .thenReturn(Map.of(
                        2L,
                        new ItemLabel(2L, "#9", title, "pull request", 9, "project", url, IntegrationKind.GITHUB),
                        4L,
                        // A document has no number, so its source also gives its title as its label.
                        new ItemLabel(4L, title, title, "document", null, "Notes", null, IntegrationKind.OUTLINE)));
        var references = new ProductReferenceQuery(
                rows, mock(WorkspaceMemberships.class), mock(AccountReferenceService.class), labels, List.of());

        var named = references.modelLabels(1L, List.of(2L, 4L));

        assertThat(named.toString()).doesNotContain("Alex Example");
        assertThat(named).containsExactlyInAnyOrderEntriesOf(Map.of(2L, "#9", 4L, "document"));
    }
}
