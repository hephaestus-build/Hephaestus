package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ExternalFeedbackPersonDataStoreTest {
    @ParameterizedTest
    @EnumSource(FeedbackCopyReadback.class)
    void shouldExportAbsenceWithoutCallingAnUncertainWriteAbsent(FeedbackCopyReadback readback) {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var mapper = new JsonMapper();
        UUID copy = UUID.randomUUID();
        var feedback = UUID.fromString("0198c0de-0000-7000-8000-000000000001");
        var custody = mock(FeedbackCopyCleanupCustody.class);
        JsonNode row = mapper.createObjectNode()
                .put("id", copy.toString())
                .put("feedbackId", feedback.toString())
                .put("workspaceId", 1)
                .put("readback", readback.name())
                .put("state", "FAILED")
                .put("lastError", "ABSENT: old diagnostic text is not authoritative")
                .put("writeStartedAt", "2026-10-14T00:00:00Z")
                .putNull("postedAt")
                .putNull("externalRef")
                .putNull("externalUrl");
        when(jdbc.query(anyString(), anyMap(), ArgumentMatchers.<RowMapper<JsonNode>>any()))
                .thenReturn(List.of(row));
        var bindings = new PersonBindings(
                mock(PersonIdentityResolver.class),
                mock(AccountMembershipWorkspaces.class),
                mock(ItemIndexService.class),
                List.of(),
                mock(BoardReviewRequesters.class),
                mock(RecordedScmWork.class));
        var store = new ExternalFeedbackPersonDataStore(
                custody,
                mock(PersonFeedbackAnswerRedaction.class),
                mock(FeedbackCopyLocations.class),
                mock(ConversationContextLocks.class),
                new FeedbackCopyLocationPersonDataStore(jdbc, mapper, bindings),
                jdbc,
                mapper,
                bindings,
                "copies",
                "feedback_copy",
                "t.feedback_id",
                "SELECT id FROM feedback",
                "id",
                1);
        var selection = new PersonDataSelection(
                List.of(new PersonDataSelection.RowKey(Map.of("id", copy.toString(), "workspace_id", "1"))));
        if (readback == FeedbackCopyReadback.ABSENT) {
            assertThat(store.externalDeliveries(selection)).isEmpty();
            return;
        }
        var refusal = catchThrowableOfType(PersonDataCopyUnresolved.class, () -> store.externalDeliveries(selection));
        verify(custody, never().description("a page that lists the copies checks none"))
                .check(anyLong(), any());

        refusal.startChecks();

        verify(custody).check(1, Set.of(feedback));
    }
}
