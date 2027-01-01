package de.tum.cit.aet.hephaestus.context.access.spi;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience.HUMAN_RECORDED_STANDING;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience.PROCESSING;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Board;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Document;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.DocumentSource;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Header;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Identity;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Indexed;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Kind;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Monitor;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.NamedRead;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Profile;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.ProjectedThread;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Proof;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.PublicRead;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Readers;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Refusal;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Repository;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Review;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.ReviewRow;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.ThreadSource;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.ThreadStanding;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Work;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.WorkRow;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Writer;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule.Writers;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ItemReadRuleTest {
    private static final ItemReadRule RULE = new ItemReadRule(Map.of(
            ScmItemEvents.REPOSITORY,
            Kind.REPOSITORY,
            ScmItemEvents.ISSUE,
            Kind.ISSUE,
            ScmItemEvents.PULL_REQUEST,
            Kind.PULL_REQUEST,
            ScmItemEvents.PULL_REQUEST_REVIEW,
            Kind.REVIEW,
            DocumentEvents.DOCUMENT,
            Kind.DOCUMENT,
            ThreadEvents.THREAD,
            Kind.THREAD,
            new ItemKind(ItemKind.CAPTURED_BOARD),
            Kind.BOARD));

    private static final Indexed ROOT = new Indexed(new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 41L), false);
    private static final Repository REPOSITORY = new Repository(ROOT, true);
    private static final Indexed PULL = new Indexed(new ItemRef(1, 4, ScmItemEvents.PULL_REQUEST, 41L), false);
    private static final WorkRow ROW =
            new WorkRow(PULL, REPOSITORY, false, ROOT.item().itemId());
    private static final Indexed REVIEW = new Indexed(new ItemRef(1, 6, ScmItemEvents.PULL_REQUEST_REVIEW, 41L), false);
    private static final Profile NO_AI = new Profile(Account.Status.ACTIVE, AiChoice.NO_AI);
    private static final Writers NONE = new Writers(PROCESSING, 0, List.of());
    private static final DocumentSource SOURCE =
            new DocumentSource(new Header(1, 2, 1, 2), "https://wiki.example.com", true, true);

    @Test
    void shouldRefuseUnknownKindsAndMissingFacts() {
        var unknown = new ItemRef(1, 2, new ItemKind("other.kind"), null);
        assertThat(RULE.decide(new Repository(new Indexed(unknown, false), true)))
                .isEqualTo(Refusal.UNKNOWN_KIND);
        var unknownWork = new WorkRow(
                new Indexed(unknown, false), REPOSITORY, false, ROOT.item().itemId());
        assertThat(RULE.decide(new Work(unknownWork, NONE))).isEqualTo(Refusal.UNKNOWN_KIND);
        var wrongWork = new WorkRow(REVIEW, REPOSITORY, false, ROOT.item().itemId());
        assertThat(RULE.decide(new Work(wrongWork, NONE))).isEqualTo(Refusal.WRONG_ITEM);
        assertThat(RULE.decide(ItemReadRule.Missing.UNAVAILABLE)).isEqualTo(Refusal.UNAVAILABLE);
        assertThat(RULE.decide(new Work(ROW, new Writers(PROCESSING, 1, List.of()))))
                .isEqualTo(Refusal.UNAVAILABLE);
        assertThat(RULE.decide(new Document(SOURCE, PROCESSING, 1, List.of()))).isEqualTo(Refusal.UNAVAILABLE);
    }

    @Test
    void shouldRequireTheCurrentRepositoryForWork() {
        assertThat(RULE.decide(REPOSITORY).allowed()).isTrue();
        assertThat(RULE.decide(new Repository(new Indexed(ROOT.item(), true), true)))
                .isEqualTo(Refusal.REMOVED);
        var issue = new Indexed(new ItemRef(1, 4, ScmItemEvents.ISSUE, 41L), false);
        for (var item : List.of(issue, PULL)) {
            assertThat(RULE.decide(new Work(
                                    new WorkRow(
                                            item, REPOSITORY, false, ROOT.item().itemId()),
                                    NONE))
                            .allowed())
                    .isTrue();
            assertThat(RULE.decide(new Work(new WorkRow(item, REPOSITORY, false, 8L), NONE)))
                    .isEqualTo(Refusal.WRONG_PARENT);
            assertThat(RULE.decide(new Work(
                            new WorkRow(item, REPOSITORY, true, ROOT.item().itemId()), NONE)))
                    .isEqualTo(Refusal.REMOVED);
        }
    }

    @Test
    void shouldRequireThePullRequestAndCheckTheReviewer() {
        var row = new ReviewRow(REVIEW, ROW, PULL.item().itemId());
        assertThat(RULE.decide(new Review(row, NONE)).allowed()).isTrue();
        assertThat(RULE.decide(new Review(row, new Writers(PROCESSING, 1, List.of(NO_AI)))))
                .isEqualTo(Refusal.NO_AI);
        assertThat(RULE.decide(new Review(new ReviewRow(REVIEW, ROW, null), NONE)))
                .isEqualTo(Refusal.WRONG_PARENT);
        var deleted = new WorkRow(PULL, REPOSITORY, true, ROOT.item().itemId());
        assertThat(RULE.decide(
                        new Review(new ReviewRow(REVIEW, deleted, PULL.item().itemId()), NONE)))
                .isEqualTo(Refusal.REMOVED);
    }

    @Test
    void shouldApplyTheSameWriterRuleToDocumentsAndCode() {
        record Case(Writer writer, Optional<Refusal> refusal) {}
        for (var test : List.of(
                new Case(Identity.UNLINKED, Optional.empty()),
                new Case(new Profile(Account.Status.UNCLAIMED, null), Optional.empty()),
                new Case(new Profile(Account.Status.ACTIVE, AiChoice.IN_HOUSE_ONLY), Optional.empty()),
                new Case(new Profile(Account.Status.BLOCKED, AiChoice.CLOUD), Optional.of(Refusal.INACTIVE_ACCOUNT)),
                new Case(Identity.MISSING_ACCOUNT, Optional.of(Refusal.MISSING_ACCOUNT)),
                new Case(Identity.CONFLICT, Optional.of(Refusal.IDENTITY_CONFLICT)),
                new Case(Identity.REMOVED, Optional.of(Refusal.REMOVED)),
                new Case(NO_AI, Optional.of(Refusal.NO_AI)))) {
            for (var audience : SourceReadAudience.values()) {
                var document = new Document(SOURCE, audience, 1, List.of(test.writer()));
                var work = new Work(ROW, new Writers(audience, 1, List.of(test.writer())));
                for (var answer : List.of(RULE.decide(document), RULE.decide(work))) {
                    if (test.refusal().isEmpty()
                            || (test.writer().equals(NO_AI) && audience == HUMAN_RECORDED_STANDING)) {
                        assertThat(answer.allowed())
                                .as("%s %s", test.writer(), audience)
                                .isTrue();
                    } else {
                        assertThat(answer).isEqualTo(test.refusal().orElseThrow());
                    }
                }
            }
        }
    }

    @Test
    void shouldCheckTheDocumentConnectionAndTheWritersChoice() {
        List<ItemReadRule.Writer> people = List.of(NO_AI);
        assertThat(RULE.decide(new Document(SOURCE, PROCESSING, 1, people))).isEqualTo(Refusal.NO_AI);
        assertThat(RULE.decide(new Document(SOURCE, HUMAN_RECORDED_STANDING, 1, people))
                        .allowed())
                .isTrue();
        var inactive = new DocumentSource(SOURCE.header(), SOURCE.serverUrl(), false, true);
        assertThat(RULE.decide(new Document(inactive, PROCESSING, 1, people))).isEqualTo(Refusal.NO_ACCESS);
        var foreign = new DocumentSource(new Header(1, 2, 3, 2), SOURCE.serverUrl(), true, true);
        assertThat(RULE.decide(new Document(foreign, PROCESSING, 0, List.of()))).isEqualTo(Refusal.WRONG_ITEM);
    }

    @Test
    void shouldCheckTheTeamBeforeProjectionOrVisibleTurnCounts() {
        var item = new ItemRef(1, 2, ThreadEvents.THREAD, 41L);
        var source = new ThreadSource(item, "a", "a");
        assertThat(RULE.decide(new ProjectedThread(source, true)).allowed()).isTrue();
        assertThat(RULE.decide(new ProjectedThread(source, false))).isEqualTo(Refusal.NO_VISIBLE_TURNS);
        assertThat(RULE.decide(new ThreadStanding(source, 2, 2)).allowed()).isTrue();
        assertThat(RULE.decide(new ThreadStanding(source, 2, 1))).isEqualTo(Refusal.NO_VISIBLE_TURNS);
        assertThat(RULE.decide(new ThreadStanding(source, 0, 0))).isEqualTo(Refusal.NO_VISIBLE_TURNS);
        for (var other : List.of(new ThreadSource(item, "a", "b"), new ThreadSource(item, " ", " "))) {
            assertThat(RULE.decide(new ProjectedThread(other, true))).isEqualTo(Refusal.NO_ACCESS);
            assertThat(RULE.decide(new ThreadStanding(other, 2, 2))).isEqualTo(Refusal.NO_ACCESS);
        }
    }

    @Test
    void shouldRequireAStandingBoardAndOneOfItsTwoUses() {
        var item = new ItemRef(1, 2, new ItemKind(ItemKind.CAPTURED_BOARD), null);
        var standing = Set.of(ItemKind.CAPTURED_BOARD);
        assertThat(RULE.decide(new Board(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW, standing))
                        .allowed())
                .isTrue();
        assertThat(RULE.decide(new Board(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, standing))
                        .allowed())
                .isTrue();
        assertThat(RULE.decide(new Board(item, SourceUsePurpose.CONVERSATIONAL_MENTORING, standing)))
                .isEqualTo(Refusal.WRONG_USE);
        assertThat(RULE.decide(new Board(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, Set.of())))
                .isEqualTo(Refusal.UNAVAILABLE);
    }

    @Test
    void shouldRequireAProofOfTheRightKindForAllReadersOnOneProvider() {
        var now = Instant.ofEpochSecond(100);
        var oldest = now.minusSeconds(30);
        var accounts = Set.of(2L, 3L);
        var readers = new Readers(1, accounts, accounts, true);
        var open = new Monitor(1, true, true, false, null, oldest, now);
        var privateRepo = new Monitor(1, false, false, true, null, oldest, now);
        var fresh = new Monitor(1, true, false, false, now, oldest, now);
        assertThat(RULE.decide(new PublicRead(open)).allowed()).isTrue();
        assertThat(RULE.decide(new PublicRead(fresh))).isEqualTo(Refusal.NO_ACCESS);
        assertThat(RULE.decide(new NamedRead(privateRepo, readers, Proof.LISTED_READERS, true))
                        .allowed())
                .isTrue();
        assertThat(RULE.decide(new NamedRead(fresh, readers, Proof.STORED_COLLABORATORS, true))
                        .allowed())
                .isTrue();
        assertThat(RULE.decide(new NamedRead(privateRepo, readers, Proof.STORED_COLLABORATORS, true)))
                .isEqualTo(Refusal.NO_ACCESS);
        assertThat(RULE.decide(new NamedRead(fresh, readers, Proof.STORED_COLLABORATORS, false)))
                .isEqualTo(Refusal.NO_ACCESS);
        for (var when : List.of(oldest, now.plusNanos(1))) {
            var stale = new Monitor(1, false, false, false, when, oldest, now);
            assertThat(RULE.decide(new NamedRead(stale, readers, Proof.STORED_COLLABORATORS, true)))
                    .isEqualTo(Refusal.NO_ACCESS);
        }
        for (var invalid : List.of(
                new Readers(1, Set.of(), Set.of(), true),
                new Readers(1, accounts, Set.of(2L), true),
                new Readers(2, accounts, accounts, true),
                new Readers(1, accounts, accounts, false))) {
            assertThat(RULE.decide(new NamedRead(privateRepo, invalid, Proof.LISTED_READERS, true)))
                    .isEqualTo(Refusal.NO_ACCESS);
        }
    }
}
