package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PersonalFeedbackTest {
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
        var plans = new ItemPlans(locks, numbers, mock(), mock(), entries, mock(), mock(), mock(), clock);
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
        var problems = mock(PlanProblemRepository.class);
        var words = mock(FindingWords.class);
        var stopped = mock(StoppedFindings.class);
        var authority = new PersonalFeedback(members, mock(), entries, problems, words, stopped);
        var id = receipt.toString();
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isFalse();
        when(entries.holdReceipt(1, 4, Place.PRIVATE, id)).thenReturn(List.of(entry));
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isFalse();
        var newest = mock(PlanProblemRepository.Newest.class);
        when(problems.newest(1, 11, List.of(problem))).thenReturn(List.of(newest));
        when(newest.getState()).thenReturn(Problem.State.OPEN);
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH))
                .as("the words may not be read any more")
                .isFalse();
        when(words.of(1, List.of(finding)))
                .thenReturn(Map.of(finding, new FindingWords.Words(problem, "words", null, List.of())));
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isTrue();
        when(stopped.among(1, List.of(finding))).thenReturn(Set.of(finding));
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH))
                .as("an admin turned the Workflow off")
                .isFalse();
        when(stopped.among(1, List.of(finding))).thenReturn(Set.of());
        when(newest.getState()).thenReturn(Problem.State.WITHDRAWN);
        assertThat(authority.hold(1, 4, receipt, Instant.EPOCH)).isFalse();
        entry.saying("correct");
        assertThat(plans.spoken(1, 11, by, "correct", "corrected", UUID.randomUUID())
                        .confirmedAt())
                .isNull();
    }
}
