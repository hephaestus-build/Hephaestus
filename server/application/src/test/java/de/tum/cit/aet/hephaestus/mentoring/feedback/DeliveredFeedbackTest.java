package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.mentoring.runtime.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans.Delivery;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.node.ObjectNode;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DeliveredFeedbackTest extends BaseUnitTest {
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final PersonalSessionOperations sessions = mock(PersonalSessionOperations.class);
    private final ProductReferenceQuery items = mock(ProductReferenceQuery.class);
    private final CheckFactsQuery checks = mock(CheckFactsQuery.class);
    private final CheckVisibilityPolicy visibility = mock(CheckVisibilityPolicy.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final DeliveredFeedback feedback = new DeliveredFeedback(developer, plans, Optional.of(sessions),
            mock(SessionComments.class), items, checks, visibility, json, mock(CommentRemovals.class));

    @Test
    void shouldNeverReadAnotherPersonsTranscript() {
        when(developer.currentDeveloperIdElseThrow()).thenReturn(7L);
        assertThat(feedback.read(2, 8)).isEmpty();
        verifyNoInteractions(plans, items, sessions, checks);
    }

    @Test
    void shouldBatchByReceiptAndDropUnconfirmedAnswersAndWithdrawalsDuringReadback() {
        var deliveries = IntStream.range(0, 51).mapToObj(i -> delivery(UUID.randomUUID().toString())).toList();
        var first = deliveries.getFirst();
        var withdrawn = deliveries.getLast();
        open(deliveries, deliveries.subList(0, 50));
        var batches = new ArrayList<Integer>();
        when(sessions.inspect(eq(2L), eq(7L), any())).thenAnswer(call -> {
            JsonNode query = call.getArgument(2);
            assertThat(query.required("op").asString()).isEqualTo("timeline");
            assertThat(query.required("section").asString()).isEqualTo("entries");
            var ids = query.required("ids");
            batches.add(ids.size());
            var transcript = json.createObjectNode();
            var entries = transcript.putArray("entries");
            entries.add(answer(ids.get(0).asString()));
            entries.add(answer(UUID.randomUUID().toString()));
            if (ids.size() > 1) {
                entries.add(answer(ids.get(1).asString()).put("deleted", true));
                entries.add(answer(ids.get(2).asString()).put("surface", "SLACK"));
                entries.add(answer(ids.get(3).asString()).put("kind", "QUESTION"));
            }
            return transcript;
        });
        var check = check();
        when(checks.support(2, List.of(first.finding(), withdrawn.finding()))).thenReturn(Map.of(
                first.finding(), new CheckFactsQuery.Support(check.id(), first.key().problem()),
                withdrawn.finding(), new CheckFactsQuery.Support(check.id(), withdrawn.key().problem())));
        permit(check);
        assertThat(feedback.read(2, 7)).extracting(DeliveredFeedback.Card::id).containsExactly(first.finding());
        assertThat(batches).containsExactly(50, 1);
    }

    @Test
    void shouldWithholdTheWholeAnswerWhenOneOfItsFindingsLosesPermission() {
        String receipt = UUID.randomUUID().toString();
        var first = delivery(receipt);
        var second = delivery(receipt);
        var both = List.of(first, second);
        open(both, both);
        var transcript = json.createObjectNode();
        transcript.putArray("entries").add(answer(receipt));
        when(sessions.inspect(eq(2L), eq(7L), any())).thenReturn(transcript);
        var check = check();
        when(checks.support(eq(2L), anyCollection())).thenReturn(Map.of(
                first.finding(), new CheckFactsQuery.Support(check.id(), first.key().problem()),
                second.finding(), new CheckFactsQuery.Support(UUID.randomUUID(), second.key().problem())));
        permit(check);
        assertThat(feedback.read(2, 7)).isEmpty();
    }

    private void permit(CheckFacts check) {
        when(checks.facts(eq(2L), anyCollection())).thenReturn(List.of(check));
        when(visibility.permitsShown(2, List.of(check), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(check.id()));
    }

    private void open(List<Delivery> before, List<Delivery> after) {
        when(developer.currentDeveloperIdElseThrow()).thenReturn(7L);
        when(plans.delivered(2, 7)).thenReturn(before).thenReturn(after);
        var reference = mock(ProviderReference.Visible.class);
        when(reference.availability()).thenReturn("AVAILABLE");
        when(items.items(2, List.of(5L))).thenReturn(Map.of(5L, new ItemRefDTO("5", "github.pull_request", null, null, reference)));
    }

    private ObjectNode answer(String receipt) {
        return json.createObjectNode().put("id", receipt).put("kind", "ANSWER").put("surface", "APP")
                .put("text", "Hello").put("createdAt", Instant.EPOCH.toString()).put("deleted", false);
    }

    private static CheckFacts check() {
        return new CheckFacts(UUID.randomUUID(), 2, UUID.randomUUID(), 3L, 4L, 5L, "v1", About.account(7, "author"),
                CheckOutcome.NOT_MET, "Summary", Instant.EPOCH, true, List.of("description"));
    }

    private static Delivery delivery(String receipt) {
        return new Delivery(5, new EntryKey(UUID.randomUUID(), "7", Place.PRIVATE), UUID.randomUUID(), receipt);
    }
}
