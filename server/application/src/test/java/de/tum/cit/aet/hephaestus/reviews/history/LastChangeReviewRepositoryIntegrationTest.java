package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

class LastChangeReviewRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemIndexService items;

    @Autowired
    LastChangeReviewRepository changes;

    @Autowired
    ChangeReviews reviews;

    @ParameterizedTest
    @EnumSource(
            value = FoundBy.class,
            names = {"WEBHOOK", "SYNC"})
    void followsThePublishedDocumentOfTheSelectedOutlineConnection(FoundBy foundBy) {
        databaseTestUtils.cleanDatabase();
        long ws = data.scenario().workspace().getId();
        var kind = new ItemKind(ItemKind.DOCUMENT);
        long connection = WorkFixtures.active(ws, kind);
        var document = WorkFixtures.supply(ws, connection, kind, "document-id", null);
        var published = EventType.PUBLISHED;
        items.record(new ItemEventInput(ws, document.itemId(), published, "first", Instant.now(), foundBy, null, null));
        assertThat(reviews.providerKinds()).contains("figma.file", kind.value()).doesNotContain("figma.board");
        assertThat(last(ws, connection, List.of("figma.file"))).isEmpty();
        var last = last(ws, connection, reviews.providerKinds()).orElseThrow();
        assertThat(last.itemId()).isEqualTo(document.itemId());
        assertThat(last.event()).isEqualTo(published.wire());
        WorkFixtures.withdraw(ws, connection, document.itemId());
        assertThat(last(ws, connection, reviews.providerKinds())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void followsOnlyProviderEventsOfTheSelectedChange(IdentityProviderType provider) {
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        var item = lookup.work(scenario.workspace(), provider, true);
        long ws = item.workspaceId();
        long connection = Objects.requireNonNull(item.connectionId());
        var at = Instant.now();
        assertThat(last(ws, connection, reviews.providerKinds())).isEmpty();
        var event = EventType.READY_FOR_REVIEW;
        items.record(new ItemEventInput(ws, item.itemId(), event, "first", at, FoundBy.WEBHOOK, null, null));
        var ready = last(ws, connection, reviews.providerKinds()).orElseThrow();
        assertThat(ready.itemId()).isEqualTo(item.itemId());
        assertThat(ready.event()).isEqualTo(event.wire());
        var pushed = EventType.NEW_VERSION;
        items.record(new ItemEventInput(
                ws, item.itemId(), pushed, "second", at.plusSeconds(1), FoundBy.WEBHOOK, null, null));
        assertThat(last(ws, connection, reviews.providerKinds()).orElseThrow().event())
                .isEqualTo(pushed.wire());
        for (var other : List.of(
                EventType.REVIEW_REQUESTED,
                EventType.REVIEW_DISMISSED,
                EventType.RETURNED_TO_DRAFT,
                EventType.REOPENED)) {
            items.record(new ItemEventInput(
                    ws,
                    item.itemId(),
                    other,
                    "second",
                    null,
                    null,
                    FoundBy.WEBHOOK,
                    null,
                    null,
                    null,
                    other.wire(),
                    null));
            assertThat(last(ws, connection, reviews.providerKinds())
                            .orElseThrow()
                            .event())
                    .as("%s changes no work", other.wire())
                    .isEqualTo(pushed.wire());
        }
        assertThat(last(data.scenario().workspace().getId(), connection, reviews.providerKinds()))
                .isEmpty();
        WorkFixtures.withdraw(ws, connection, item.itemId());
        assertThat(last(ws, connection, reviews.providerKinds())).isEmpty();
    }

    /** As the work of this workspace asks for it. */
    private Optional<LastChangeReviewRepository.Decision> last(long workspace, long connection, List<String> kinds) {
        return OrganizationJobs.workspace(workspace).call(() -> changes.last(workspace, connection, kinds));
    }
}
