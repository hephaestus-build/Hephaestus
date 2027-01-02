package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.Freshness;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class CheckFreshnessTest {
    private static final Instant READ = Instant.parse("2026-11-03T14:05:00Z");
    private final ProductItemQuery items = mock();
    private final CheckRepository checks = mock();
    private final ReadVersions versions = mock();
    private final CheckFreshness freshness = new CheckFreshness(items, checks, versions);
    private final ItemRef item = new ItemRef(1, 7, new ItemKind("github.pull_request"), null);
    private final UUID review = UUID.randomUUID();
    private final UUID description = UUID.randomUUID();
    private final UUID discussion = UUID.randomUUID();
    private final ItemVersion pinned = new ItemVersion("head", "base");
    private final List<CheckFreshness.Claim> claims = List.of(
            new CheckFreshness.Claim(description, 1, review, 3, 7),
            new CheckFreshness.Claim(discussion, 1, review, 4, 7));

    private void ready() {
        when(items.findAll(eq(1L), any())).thenReturn(Map.of(7L, item));
        when(checks.pins(eq(1L), any()))
                .thenReturn(List.of(
                        new CheckPin(description, review, 7, "head", "base", null, ReviewAudience.PERSONAL),
                        new CheckPin(discussion, review, 7, "head", "base", null, ReviewAudience.PERSONAL)));
        when(versions.times(eq(1L), any())).thenReturn(Map.of(description, READ, discussion, READ.plusSeconds(5)));
    }

    @Test
    void editingDiscussionAffectsOnlyTheCheckThatReadIt() {
        ready();
        when(items.compareRevision(item, pinned)).thenReturn(Currentness.CURRENT);
        when(versions.compare(any(), eq(description), eq(7L), eq(pinned))).thenReturn(ReadVersions.State.SAME);
        when(versions.compare(any(), eq(discussion), eq(7L), eq(pinned)))
                .thenReturn(ReadVersions.State.CHANGED, ReadVersions.State.UNAVAILABLE);
        assertThat(freshness.currentness(1, claims))
                .containsEntry(description, Currentness.CURRENT)
                .containsEntry(discussion, Currentness.STALE);
        assertThat(freshness.currentness(1, claims))
                .containsEntry(description, Currentness.CURRENT)
                .containsEntry(discussion, Currentness.UNVERIFIABLE);
    }

    @Test
    void aDifferentHeadIsStaleEvenWhenReadingTheDiscussionWouldFail() {
        ready();
        when(items.compareRevision(item, pinned)).thenReturn(Currentness.STALE);
        assertThat(freshness.currentness(1, claims).values()).hasSize(2).containsOnly(Currentness.STALE);
    }

    @Test
    void aSourceOutageIsNotProofOfAnEdit() {
        ready();
        when(items.compareRevision(item, pinned)).thenReturn(Currentness.UNVERIFIABLE);
        assertThat(freshness.currentness(1, claims).values()).hasSize(2).containsOnly(Currentness.UNVERIFIABLE);
    }

    @Test
    void aReplacementAndLostWorkKeepTheirOriginalReadTimes() {
        ready();
        when(checks.findReplacedIds(eq(1L), any())).thenReturn(List.of(description));
        when(items.compareRevision(item, pinned)).thenReturn(Currentness.CURRENT);
        var facts = claims.stream()
                .map(claim -> {
                    CheckFacts fact = mock();
                    when(fact.id()).thenReturn(claim.id());
                    when(fact.reviewId()).thenReturn(review);
                    when(fact.workspaceId()).thenReturn(1L);
                    when(fact.practiceId()).thenReturn(claim.practiceId());
                    when(fact.itemId()).thenReturn(7L);
                    return fact;
                })
                .toList();
        assertThat(freshness.freshness(1, facts, Map.of()))
                .containsEntry(discussion, Freshness.lapsed(NoLongerHolds.WORK_GONE, READ.plusSeconds(5)));
        assertThat(freshness.freshness(1, facts.subList(0, 1), Map.of(7L, item)))
                .containsEntry(description, Freshness.lapsed(NoLongerHolds.NEWER_CHECK, READ));
    }

    @Test
    void aForeignClaimMustNotReachEvidenceOrTheProvider() {
        assertThatThrownBy(() -> freshness.currentness(2, claims)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(items, checks, versions);
    }
}
