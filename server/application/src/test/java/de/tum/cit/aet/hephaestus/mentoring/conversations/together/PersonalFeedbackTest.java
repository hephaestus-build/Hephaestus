package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PersonalFeedbackTest {
    @Test
    void openingThePageMarksOnlyTheDeliveryShownBeforeACorrection() {
        var entries = mock(PlanEntryRepository.class);
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var plans = new ItemPlans(mock(), mock(), mock(), mock(), entries, mock(), mock(), clock);
        var key = new EntryKey(UUID.randomUUID(), "7", Place.PRIVATE);
        var finding = UUID.randomUUID();
        var group = new EntryKey(key.problem(), "7", Place.WORK);
        var own = new PlanEntry(1, 11, key);
        var shared = new PlanEntry(1, 11, group);
        own.pin(finding);
        own.receipt("private", Instant.EPOCH);
        shared.pin(finding);
        shared.receipt("edited", Instant.EPOCH.plusSeconds(5));
        when(entries.delivered(1, 7, Entry.State.SAID)).thenReturn(List.of(own, shared));
        var shown = Set.of(
                new ItemPlans.Delivery(11, key, finding, "private", Instant.EPOCH),
                new ItemPlans.Delivery(11, group, finding, "edited", Instant.EPOCH));

        assertThat(plans.openPage(1, 7, shown)).isEmpty();

        verify(entries).opened(1, 7, List.of(own.getId()), Instant.EPOCH);
    }

    @Test
    void oneConfirmedTakeCanStartAMessageWhileItsPrivateFindingStillStands() {
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var numbers = mock(ItemNumberRepository.class);
        var number = mock(ItemNumber.class);
        when(numbers.lock(1, 11)).thenReturn(Optional.of(number));
        when(number.getItemId()).thenReturn(11L);
        when(number.getWorkspaceId()).thenReturn(1L);
        var entries = mock(PlanEntryRepository.class);
        var locks =
                new PlanLock(mock(), mock(), numbers, mock(), mock(), entries, mock(), mock(), mock(), clock, mock());
        var plans = new ItemPlans(locks, numbers, mock(), mock(), entries, mock(), mock(), clock);
        var problem = UUID.randomUUID();
        var finding = UUID.randomUUID();
        var receipt = UUID.randomUUID();
        var entry = new PlanEntry(1, 11, new EntryKey(problem, People.person(4), Place.PRIVATE));
        entry.saying("take");
        entry.pin(finding);
        when(entries.of(1, 11)).thenReturn(List.of(entry));
        var by = Sessions.personal(1, 4);
        assertThat(plans.spoken(1, 11, Sessions.personal(1, 5), "take", "words", receipt)
                        .confirmedAt())
                .isNull();
        assertThat(plans.spoken(1, 11, by, "another", "words", receipt).confirmedAt())
                .isNull();
        assertThat(plans.spoken(1, 11, by, "take", "words", receipt).confirmedAt())
                .isEqualTo(Instant.EPOCH);
        assertThat(plans.spoken(1, 11, by, "take", "words", receipt).confirmedAt())
                .isNull();

        var members = mock(Members.class);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        var assessments = mock(AssessmentPort.class);
        var authority = new PersonalFeedback(members, mock(), entries, assessments);
        var id = receipt.toString();
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isFalse();
        when(entries.holdReceipt(1, 4, Place.PRIVATE, id)).thenReturn(List.of(entry));
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isFalse();
        var check = mock(AssessmentPort.Check.class);
        when(assessments.checkOfProblem(1, 4, problem)).thenReturn(Optional.of(check));
        when(check.itemId()).thenReturn(11L);
        when(check.problems())
                .thenReturn(List.of(new AssessmentPort.Problem(problem, finding, Severity.MAJOR, "words", null, null)));
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isTrue();
        when(check.problems())
                .thenReturn(List.of(
                        new AssessmentPort.Problem(problem, UUID.randomUUID(), Severity.MAJOR, "changed", null, null)));
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isFalse();
        entry.saying("correct");
        assertThat(plans.spoken(1, 11, by, "correct", "corrected", UUID.randomUUID())
                        .confirmedAt())
                .isNull();
    }
}
