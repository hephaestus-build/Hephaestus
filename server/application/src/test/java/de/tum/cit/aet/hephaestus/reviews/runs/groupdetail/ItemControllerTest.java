package de.tum.cit.aet.hephaestus.reviews.runs.groupdetail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.ItemTraceQueryService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

class ItemControllerTest extends BaseUnitTest {
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ItemTraceQueryService trace = mock(ItemTraceQueryService.class);
    private final ProductItemDirectoryQuery directory = mock(ProductItemDirectoryQuery.class);
    private final ItemController controller =
            new ItemController(directory, items, trace, mock(PracticeProfileReviewService.class));
    private final WorkspaceContext workspace = new WorkspaceContext(1L, "pilot", "Pilot", null, null, Set.of());
    private final ItemRef item = new ItemRef(1L, 2L, new ItemKind("github.pull_request"), null);

    @Test
    void shouldPageTheRepositoryPickerAcrossBothCodeProviders() {
        var request = PageRequest.of(1, 25);
        when(directory.repositories(1, request)).thenReturn(Page.empty(request));
        var page = controller.list(workspace, "repository", 1, 25);
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(25);
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"VERSION_UNAVAILABLE", "SOURCE_NOT_READY"})
    void shouldReturnAnItemWithUnknownFactsWhenItsVersionIsUnavailable(ItemCaptureCode code) {
        when(items.require(1L, 2L)).thenReturn(item);
        when(items.currentState(item)).thenThrow(new ItemCaptureException(code, "Unknown"));
        var reference = new ItemRefDTO("2", "github.pull_request", "4", null, ProviderReference.UNAVAILABLE);
        when(trace.requireItem(1L, 2L)).thenReturn(reference);

        var result = controller.facts(workspace, 2L);

        assertThat(result.item()).isEqualTo(reference);
        assertThat(result.facts()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"ITEM_REMOVED", "ITEM_NOT_VISIBLE", "CONSENT_WITHHELD"})
    void shouldFindNoFactsForWorkThatIsGoneOrUnreadable(ItemCaptureCode code) {
        when(items.require(1L, 2L)).thenReturn(item);
        when(items.currentState(item)).thenThrow(new ItemCaptureException(code, "Unavailable"));

        assertThatThrownBy(() -> controller.facts(workspace, 2L)).isInstanceOf(EntityNotFoundException.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"CAPTURE_FAILED", "CHECKOUT_UNVERIFIED", "OCCASION_EVIDENCE_UNAVAILABLE"})
    void shouldKeepOtherCaptureFailuresVisible(ItemCaptureCode code) {
        when(items.require(1L, 2L)).thenReturn(item);
        var failure = new ItemCaptureException(code, "Capture failed");
        when(items.currentState(item)).thenThrow(failure);

        assertThatThrownBy(() -> controller.facts(workspace, 2L)).isSameAs(failure);
    }
}
