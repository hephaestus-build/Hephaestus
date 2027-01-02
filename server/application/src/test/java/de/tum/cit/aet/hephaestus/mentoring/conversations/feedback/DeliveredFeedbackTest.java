package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Delivery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionAnswers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class DeliveredFeedbackTest extends BaseUnitTest {
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final PersonalSessionOperations sessions = mock(PersonalSessionOperations.class);
    private final ProductReferenceQuery items = mock(ProductReferenceQuery.class);
    private final CheckFactsQuery checks = mock(CheckFactsQuery.class);
    private final CheckVisibilityPolicy visibility = mock(CheckVisibilityPolicy.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final SessionComments comments = mock(SessionComments.class);
    private final CommentRemovals removals = mock(CommentRemovals.class);
    private final ItemDescriptorRegistry descriptors = mock(ItemDescriptorRegistry.class);
    private final DeliveredFeedback feedback = new DeliveredFeedback(
            developer,
            plans,
            new SessionAnswers(Optional.of(sessions), json),
            comments,
            items,
            checks,
            visibility,
            removals,
            descriptors);

    @Test
    void shouldNeverReadAnotherPersonsTranscript() {
        when(developer.currentDeveloperIdElseThrow()).thenReturn(7L);
        assertThat(feedback.read(2, 8)).isEmpty();
        verifyNoInteractions(plans, items, sessions, checks);
    }

    @Test
    void shouldBatchByReceiptAndDropUnconfirmedAnswersAndWithdrawalsDuringReadback() {
        var deliveries = IntStream.range(0, 51)
                .mapToObj(i -> delivery(UUID.randomUUID().toString()))
                .toList();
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
        when(checks.support(2, List.of(first.finding(), withdrawn.finding())))
                .thenReturn(Map.of(
                        first.finding(),
                                new CheckFactsQuery.Support(
                                        check.id(), first.key().problem()),
                        withdrawn.finding(),
                                new CheckFactsQuery.Support(
                                        check.id(), withdrawn.key().problem())));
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
        when(checks.support(eq(2L), anyCollection()))
                .thenReturn(Map.of(
                        first.finding(),
                                new CheckFactsQuery.Support(
                                        check.id(), first.key().problem()),
                        second.finding(),
                                new CheckFactsQuery.Support(
                                        UUID.randomUUID(), second.key().problem())));
        permit(check);
        assertThat(feedback.read(2, 7)).isEmpty();
    }

    @Test
    void shouldShowOnlyTheConfirmedCommentAndWithdrawItByItsOriginalReceipt() {
        var check = check();
        var id = UUID.randomUUID();
        var entry = new EntryKey(UUID.randomUUID(), "7", Place.WORK);
        var point = new Delivery(5, entry, id, "comment-42", Instant.EPOCH.plusSeconds(60));
        open(List.of(point), List.of(point));
        permit(check);
        when(developer.currentDeveloperId()).thenReturn(Optional.of(7L));
        when(descriptors.require(new ItemKind("github.pull_request"))).thenReturn(new PullRequestItemDescriptor());
        var findings = Set.of(new Finding(check.id().toString(), id.toString(), new ProviderVersion("b".repeat(40))));
        var source = new IntegrationActions.Source(
                new Principal(2, 3, 4, "notebook", "team", "bot"),
                new Cause(new Receiver(2, 3), Optional.empty(), "question", Instant.EPOCH),
                "session",
                "answer",
                "5",
                Optional.empty(),
                new Integration.State(new ProviderVersion("b".repeat(40)), "readers", "last", "open"),
                "comment",
                "answer",
                false,
                List.of(findings));
        var original = new IntegrationActions.Original(source, new Location(point.receipt(), "5"), findings);
        var intent = new Intent(
                "answer",
                "shared:5",
                Intent.Kind.TELL,
                List.of(entry),
                List.of(List.of("summary")),
                List.of(),
                3,
                Intent.State.CONFIRMED,
                null,
                point.receipt());
        var comment =
                new SessionComments.Comment(point.receipt(), "Look at the missing branch.", original, intent, true);
        when(comments.delivered(2, 5)).thenReturn(List.of(comment));
        when(checks.support(2, List.of(id)))
                .thenReturn(Map.of(id, new CheckFactsQuery.Support(check.id(), entry.problem())));
        var access = mock(QuoteAccess.class);
        when(access.mayOpen(5L)).thenReturn(true);
        var proof = new FeedbackBasisRead(
                checks,
                visibility,
                mock(FeedbackViews.class),
                new QuotesInText(checks, mock(EvidenceRepository.class)),
                comments,
                descriptors);
        var message = new FeedbackQueryRepository.Message(
                id,
                check.id(),
                entry.problem(),
                check.reviewId(),
                5,
                "github.pull_request",
                3,
                7L,
                "GITHUB",
                point.receipt(),
                point.deliveredAt(),
                false);
        when(checks.readableByStaff(2, Set.of(check.id()))).thenReturn(Set.of(check.id()));
        when(visibility.permitsHistory(2, List.of(check), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(check.id()))
                .thenReturn(Set.of());
        assertThat(Objects.requireNonNull(
                                proof.readAll(2, List.of(message), access).get(id))
                        .body())
                .isEqualTo(comment.text());
        assertThat(Objects.requireNonNull(
                                proof.readAll(2, List.of(message), access).get(id))
                        .body())
                .isNull();
        var workspace = mock(WorkspaceContext.class);
        when(workspace.id()).thenReturn(2L);
        var cards = new FeedbackCardController(feedback, developer);
        assertThat(cards.getFeedbackCard(workspace, id).getBody())
                .isInstanceOfSatisfying(FeedbackCardDTO.Posted.class, card -> {
                    assertThat(card.copies()).hasSize(1);
                    assertThat(card.problems())
                            .extracting(FeedbackCardDTO.CardProblemDTO::problemId)
                            .containsExactly(entry.problem());
                });
        var card = feedback.read(2, 7).getFirst();
        var query = new CheckFeedbackQuery(feedback, mock(FeedbackResponseRepository.class), mock(QuotesInText.class));
        assertThat(query.summary(2, 7, check.reviewId(), 5, check.id())
                        .orElseThrow()
                        .text())
                .isEqualTo(card.text());
        assertThat(query.summary(2, 7, UUID.randomUUID(), 5, check.id())).isEmpty();
        assertThat(query.summary(2, 7, check.reviewId(), 6, check.id())).isEmpty();
        assertThat(query.own(2, 7, List.of(check.id()))
                        .getOrDefault(check.id(), List.of())
                        .getFirst()
                        .copies())
                .containsExactly(card.copy());
        assertThat(feedback.onWork(2, 7, 6)).isEmpty();
        var shared = feedback.onWork(2, 7, 5).getFirst();
        assertThat(shared.finding()).isEqualTo(id);
        assertThat(shared.version()).isEqualTo(4L);
        assertThat(shared.copy().id()).isEqualTo(card.copy().id());
        assertThat(shared.copy().kindLabel().code()).isEqualTo("feedback.copy-kind.summary");
        assertThat(shared.copy().externalRef()).isEqualTo(point.receipt());
        assertThat(card.removable()).isTrue();
        assertThat(card.at()).isEqualTo(Instant.EPOCH.plusSeconds(60));
        when(removals.save(eq(2L), eq(5L), anyString(), eq(List.of(entry)))).thenReturn(true);
        feedback.withdraw(2, card);
        verify(comments).withdraw(eq(comment), anyString());
        when(comments.delivered(2, 5)).thenReturn(List.of());
        assertThat(feedback.onWork(2, 7, 5)).isEmpty();
        assertThatThrownBy(() -> cards.getFeedbackCard(workspace, id)).isInstanceOf(EntityNotFoundException.class);
        assertThat(query.summary(2, 7, check.reviewId(), 5, check.id())).isEmpty();
        verifyNoInteractions(sessions);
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
        when(items.items(2, List.of(5L)))
                .thenReturn(Map.of(5L, new ItemRefDTO("5", "github.pull_request", null, null, reference)));
    }

    private ObjectNode answer(String receipt) {
        return json.createObjectNode()
                .put("id", receipt)
                .put("kind", "ANSWER")
                .put("surface", "APP")
                .put("text", "Hello")
                .put("createdAt", Instant.EPOCH.toString())
                .put("deleted", false);
    }

    private static CheckFacts check() {
        return new CheckFacts(
                UUID.randomUUID(),
                2,
                UUID.randomUUID(),
                3L,
                4L,
                5L,
                ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "A change", null)
                        .value(),
                About.account(7, "author"),
                CheckOutcome.NOT_MET,
                "Summary",
                Instant.EPOCH,
                true,
                List.of("description"));
    }

    private static Delivery delivery(String receipt) {
        return new Delivery(
                5, new EntryKey(UUID.randomUUID(), "7", Place.PRIVATE), UUID.randomUUID(), receipt, Instant.EPOCH);
    }
}
