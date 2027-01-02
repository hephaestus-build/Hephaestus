package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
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
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommentLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringCards;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Delivery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionAnswers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingOrigins;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StaffFindings;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class DeliveredFeedbackTest extends BaseUnitTest {
    private final CurrentDeveloperLookup developer = mock(CurrentDeveloperLookup.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final PersonalSessionOperations sessions = mock(PersonalSessionOperations.class);
    private final ProductReferenceQuery items = mock(ProductReferenceQuery.class);
    private final FindingWords words = mock(FindingWords.class);
    private final FindingOrigins origins = mock(FindingOrigins.class);
    private final CheckFactsQuery checks = mock(CheckFactsQuery.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final SessionComments comments = mock(SessionComments.class);
    private final AuthorRemovals removals = mock(AuthorRemovals.class);
    private final ItemDescriptorRegistry descriptors = mock(ItemDescriptorRegistry.class);
    private final CommentLinks links = mock(CommentLinks.class);
    private final LearningEntries learning = mock(LearningEntries.class);
    private final DeliveredFeedback feedback = new DeliveredFeedback(
            developer,
            plans,
            new SessionAnswers(Optional.of(sessions), json),
            comments,
            items,
            words,
            origins,
            mock(OwnerScope.class),
            TransactionOperations.withoutTransaction(),
            removals,
            descriptors,
            links,
            learning);

    @Test
    void shouldNeverReadAnotherPersonsTranscript() {
        when(developer.currentDeveloperIdElseThrow()).thenReturn(7L);
        assertThat(feedback.read(2, 8)).isEmpty();
        verifyNoInteractions(plans, items, sessions, words);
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
        said(version(first), version(withdrawn));
        assertThat(feedback.read(2, 7)).extracting(DeliveredFeedback.Card::id).containsExactly(version(first));
        assertThat(batches).containsExactly(50, 1);
    }

    @Test
    void shouldWithholdTheWholeAnswerWhenTheWordsOfOneOfItsFindingsAreGone() {
        String receipt = UUID.randomUUID().toString();
        var first = delivery(receipt);
        var second = delivery(receipt);
        var both = List.of(first, second);
        open(both, both);
        var transcript = json.createObjectNode();
        transcript.putArray("entries").add(answer(receipt));
        when(sessions.inspect(eq(2L), eq(7L), any())).thenReturn(transcript);
        said(version(first));
        assertThat(feedback.read(2, 7)).isEmpty();
    }

    @Test
    void shouldShowOnlyTheConfirmedCommentAndWithdrawItByItsOriginalReceipt() {
        var check = check();
        var id = UUID.randomUUID();
        var entry = new EntryKey(UUID.randomUUID(), "7", Place.WORK);
        var point = new Delivery(5, entry, id, "comment-42", Instant.EPOCH.plusSeconds(60));
        open(List.of(point), List.of(point));
        said(id);
        when(origins.of(eq(2L), eq(7L), anyCollection()))
                .thenReturn(Map.of(
                        id,
                        new FindingOrigins.Origin(
                                check.reviewId(),
                                Objects.requireNonNull(check.revision()),
                                Set.of(check.id()),
                                Set.of(11L))));
        when(learning.withIds(2, Set.of(11L)))
                .thenReturn(List.of(new LearningEntries.Entry(
                        11,
                        "test-branches",
                        LearningType.PRACTICE,
                        LearningState.ACTIVE,
                        12,
                        "Test each branch",
                        "",
                        null,
                        null,
                        List.of(),
                        List.of())));
        when(checks.facts(eq(2L), anyCollection())).thenReturn(List.of(check));
        when(developer.currentDeveloperId()).thenReturn(Optional.of(7L));
        when(descriptors.require(new ItemKind("github.pull_request"))).thenReturn(new PullRequestItemDescriptor());
        var findings = Set.of(new Finding(id.toString(), new ProviderVersion("b".repeat(40))));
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
        var url = "https://github.com/acme/shop/pull/42#issuecomment-42";
        when(links.link(any(ProviderReference.Visible.class), eq(point.receipt())))
                .thenReturn(url);
        var access = mock(QuoteAccess.class);
        when(access.mayOpen(5L)).thenReturn(true);
        var findingsForStaff = mock(StaffFindings.class);
        var quotes = mock(QuotesInText.class);
        when(quotes.of(eq(2L), anyMap(), eq(access)))
                .thenReturn(Map.of(id, new QuotesInText.Words(true, List.of(), List.of())));
        var proof = new FeedbackBasisRead(findingsForStaff, quotes, comments, descriptors);
        var message = new FeedbackQueryRepository.Message(
                id, check.reviewId(), 5, "github.pull_request", 7L, point.receipt(), point.deliveredAt(), false);
        when(findingsForStaff.of(eq(2L), anyCollection()))
                .thenReturn(Map.of(
                        id,
                        new StaffFindings.Said(
                                entry.problem(),
                                5,
                                Objects.requireNonNull(check.revision()),
                                "A branch is missing.",
                                List.of(),
                                List.of())))
                .thenReturn(Map.of());
        assertThat(Objects.requireNonNull(
                                proof.readAll(2, List.of(message), access).get(id))
                        .body())
                .isEqualTo(comment.text());
        // An erasure took the Finding away.
        assertThat(proof.readAll(2, List.of(message), access)).isEmpty();
        var workspace = mock(WorkspaceContext.class);
        when(workspace.id()).thenReturn(2L);
        var cards = new FeedbackCardController(feedback, mock(RecurringCards.class), developer);
        assertThat(cards.getFeedbackCard(workspace, id).getBody())
                .isInstanceOfSatisfying(FeedbackCardDTO.Posted.class, card -> {
                    assertThat(card.copies()).hasSize(1);
                    assertThat(card.problems())
                            .extracting(FeedbackCardDTO.CardProblemDTO::problemId)
                            .containsExactly(entry.problem());
                });
        var card = feedback.read(2, 7).getFirst();
        var query = new CheckFeedbackQuery(feedback, mock(FeedbackResponseRepository.class));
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
        var shared = card.onPage();
        assertThat(shared.id()).isEqualTo(card.copy().id());
        assertThat(shared.kindLabel().code()).isEqualTo("feedback.copy-kind.summary");
        assertThat(shared.externalRef()).isEqualTo(point.receipt());
        assertThat(shared.externalUrl()).isEqualTo(url);
        assertThat(card.copy().externalUrl()).isEqualTo(url);
        assertThat(card.removable()).isTrue();
        assertThat(feedback.onWork(2, 7, 5)).singleElement().satisfies(one -> {
            assertThat(one.id()).isEqualTo(id);
            assertThat(one.copy()).isEqualTo(shared);
            assertThat(one.practices())
                    .containsExactly(new DeliveredFeedbackPracticeDTO("test-branches", "Test each branch"));
        });
        assertThat(feedback.onWork(2, 7, 6)).isEmpty();
        assertThat(card.at()).isEqualTo(Instant.EPOCH.plusSeconds(60));
        feedback.withdraw(2, card);
        verify(removals).ask(2, 5, "answer");
        when(comments.delivered(2, 5)).thenReturn(List.of());
        assertThat(feedback.read(2, 7)).isEmpty();
        assertThatThrownBy(() -> cards.getFeedbackCard(workspace, id)).isInstanceOf(EntityNotFoundException.class);
        assertThat(query.summary(2, 7, check.reviewId(), 5, check.id())).isEmpty();
        verifyNoInteractions(sessions);
    }

    /** These versions of Findings may still be read. The words of each other version are gone. */
    private void said(UUID... versions) {
        when(words.of(eq(2L), anyCollection()))
                .thenReturn(Arrays.stream(versions)
                        .collect(Collectors.toMap(
                                Function.identity(),
                                _ -> new FindingWords.Words(UUID.randomUUID(), "Summary", null, List.of()))));
        when(origins.of(eq(2L), eq(7L), anyCollection())).thenAnswer(call -> {
            Collection<UUID> asked = call.getArgument(2);
            return asked.stream()
                    .collect(Collectors.toMap(
                            Function.identity(),
                            _ -> new FindingOrigins.Origin(UUID.randomUUID(), "version", Set.of(), Set.of())));
        });
    }

    private static UUID version(Delivery delivery) {
        return Objects.requireNonNull(delivery.findingVersion());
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
