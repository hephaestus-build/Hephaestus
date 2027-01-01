package de.tum.cit.aet.hephaestus.context.commands.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Allowed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.FollowedRepositories;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.LiveHead;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/** The comment of a session with several texts, over a tool that holds its texts in memory. */
class WorkCommentsTest extends BaseUnitTest {
    private static final Target PULL_REQUEST = new Target(1L, 10L, "scm.pull_request", "77#42");
    private static final String KEY = "act:v1:" + "a".repeat(40);
    private static final String LATER_KEY = "act:v1:" + "b".repeat(40);
    private static final String HEAD = "c".repeat(40);
    private static final String NOTES = """
            [{"path":"a/B.java","line":5,"side":"NEW","text":"Close the stream."},
             {"path":"README.md","text":"Say how to run it."}]""";
    private static final Map<String, String> RECORDS =
            Map.of("text", "of.the.text", "notes.0", "of.note.0", "notes.1", "of.note.1");
    private static final Map<String, String> INPUTS = Map.of("text", "Two remarks.", "notes", NOTES, "head", HEAD);

    private final MemoryWriter tool = new MemoryWriter();
    private final ActiveConnections connections = mock(ActiveConnections.class);
    private final ActionTargets work = mock(ActionTargets.class);
    private final ActionPerformer replies = mock(ActionPerformer.class);
    private WorkComments comments;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var repositories = mock(FollowedRepositories.class);
        lenient().when(repositories.path(1L, 10L, 77L)).thenReturn(Optional.of("owner/repo"));
        lenient()
                .when(connections.findActive(1L, 10L))
                .thenReturn(
                        Optional.of(ActiveConnectionFixtures.token(IntegrationKind.GITHUB, 10L, "https://github.com")));
        lenient()
                .when(work.locate(1L, 10L, "scm.pull_request", "77#42"))
                .thenReturn(Optional.of(new ActionTargets.Located(5L, "https://github.com", "owner/repo#42", 8720L)));
        ObjectProvider<InlineCommentWriter> writers = mock(ObjectProvider.class);
        lenient().when(writers.stream()).thenAnswer(_ -> Stream.<InlineCommentWriter>of(tool));
        ObjectProvider<ActionTargets> targets = mock(ObjectProvider.class);
        lenient().when(targets.stream()).thenAnswer(_ -> Stream.of(work));
        comments = new WorkComments(
                new RepositoryActions(connections, repositories, Clock.systemUTC()),
                connections,
                writers,
                targets,
                ScmFeedbackFixtures.formatter(),
                JsonMapper.builder().build(),
                Clock.systemUTC());
    }

    private static Call call(String key, Map<String, String> inputs) {
        return new Call(PULL_REQUEST, key, Account.APP, null, inputs, RECORDS);
    }

    private ActionPerformer post() {
        return comments.post(IntegrationKind.GITHUB);
    }

    private static String signed(String record) {
        return ScmCommentFormatter.provenanceLine(record);
    }

    private String posted() {
        return ((Performed.Done) post().perform(call(KEY, INPUTS))).nativeId();
    }

    @Test
    void shouldPublishTheTextAndTheNotesWithOneCallAndFindThemByTheKey() {
        assertThat(post().find(call(KEY, INPUTS))).isEqualTo(new Found.Absent());

        assertThat(posted()).isEqualTo("parts summary=R1 n0=R2 n1=R3");

        assertThat(tool.publications).isEqualTo(1);
        assertThat(tool.texts.get("R1"))
                .contains("Two remarks.", "key=" + KEY + " part=summary", signed("of.the.text"));
        assertThat(tool.texts.get("R2")).contains(signed("of.note.0"));
        assertThat(tool.texts.get("R3")).contains("Say how to run it.", "key=" + KEY + " part=n1", signed("of.note.1"));
        assertThat(post().find(call(KEY, INPUTS))).isEqualTo(new Found.Present("parts summary=R1 n0=R2 n1=R3"));
        assertThat(post().find(call(LATER_KEY, INPUTS))).isEqualTo(new Found.Absent());
    }

    @Test
    void shouldNameThePartThatACompleteReadDoesNotFind() {
        posted();
        tool.texts.remove("R2");

        assertThat(post().find(call(KEY, INPUTS))).isEqualTo(new Found.Present("parts summary=R1 n0= n1=R3"));
    }

    @Test
    void shouldNotKnowTheOutcomeWhenTheAnswerIsLostOrThePlaceIsUnreadable() {
        tool.loseAnswer = true;
        assertThat(post().perform(call(KEY, INPUTS))).isEqualTo(new Performed.Unknown());

        lenient().when(work.locate(1L, 10L, "scm.pull_request", "77#42")).thenReturn(Optional.empty());
        assertThat(post().find(call(KEY, INPUTS))).isEqualTo(new Found.Unknown());
    }

    @Test
    void shouldPublishNothingWhenTheActionIsStoppedAfterItsTextsWerePrepared() {
        assertThat(post().perform(call(KEY, INPUTS), () -> false)).isInstanceOf(Performed.NotNow.class);

        assertThat(tool.publications).isZero();
        assertThat(tool.texts).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(LiveHead.class)
    void shouldPostOnlyOnTheReviewedVersion(LiveHead head) {
        tool.head = head;

        var performed = post().perform(call(KEY, INPUTS));

        assertThat(performed)
                .isInstanceOf(
                        switch (head) {
                            case CURRENT -> Performed.Done.class;
                            case MOVED, SOURCE_BRANCH_MISSING, REPLACED -> Performed.NotWanted.class;
                            case RATE_LIMITED, READ_FAILED -> Performed.NotNow.class;
                        });
        assertThat(tool.publications).isEqualTo(head == LiveHead.CURRENT ? 1 : 0);
    }

    @ParameterizedTest
    @CsvSource({"COMMAND_AMBIGUOUS, false", "ANCHOR_VERSION_MISSING, false", "RATE_LIMITED, true"})
    void shouldTryAgainOnlyWhatCanWorkLater(CopyNotSentReason reason, boolean later) {
        tool.notSent = reason;

        assertThat(post().perform(call(KEY, INPUTS)))
                .isInstanceOf(later ? Performed.NotNow.class : Performed.Refused.class);
    }

    @Test
    void shouldCountATryOfWhichTheToolRefusedOneText() {
        tool.notSent = CopyNotSentReason.DRAFTS_DISCARDED;

        assertThat(post().perform(call(KEY, INPUTS))).isInstanceOf(Performed.Again.class);
    }

    @Test
    void shouldLookForPreparedTextsWhenDeliveryStopsInTheMiddle() {
        tool.heldAfterStaging = true;
        assertThat(post().perform(call(KEY, INPUTS))).isEqualTo(new Performed.Unknown());

        tool.heldBeforeStaging = true;
        assertThat(post().perform(call(KEY, INPUTS))).isInstanceOf(Performed.NotNow.class);
    }

    @Test
    void shouldNotCallAHalfDoneRemovalRefused() {
        String nativeId = posted();
        tool.foreign = "R2";

        assertThat(comments.remove(IntegrationKind.GITHUB, replies).perform(call(LATER_KEY, Map.of("reply", nativeId))))
                .isEqualTo(new Performed.Unknown());
    }

    @ParameterizedTest
    @CsvSource({"head, HEAD", "base, abc", "replyTo, 0"})
    void shouldRefuseAnInvalidReferenceBeforeAnyCall(String input, String value) {
        var inputs = new LinkedHashMap<>(INPUTS);
        inputs.put(input, value);

        assertThat(post().perform(call(KEY, inputs))).isInstanceOf(Performed.Refused.class);
        assertThat(post().perform(call(KEY, Map.of("head", HEAD))))
                .isEqualTo(new Performed.Refused("The comment has neither a text nor notes."));
        assertThat(tool.publications).isZero();
    }

    @Test
    void shouldChangeOnePartAndKeepItsIdentity() {
        String nativeId = posted();
        var edit = call(LATER_KEY, Map.of("reply", nativeId, "part", "n0", "text", "Close `in`."));
        var performer = comments.edit(IntegrationKind.GITHUB, replies);
        assertThat(performer.find(edit)).isEqualTo(new Found.Absent());

        assertThat(performer.perform(edit)).isEqualTo(new Performed.Done("parts n0=R2"));

        assertThat(tool.texts.get("R2"))
                .startsWith("Close `in`.")
                .contains("AI-generated", signed("of.the.text"))
                .doesNotContain("of.note.0");
        assertThat(performer.find(edit)).isEqualTo(new Found.Present("parts n0=R2"));
        assertThat(post().find(call(KEY, INPUTS))).isEqualTo(new Found.Present(nativeId));
        assertThat(tool.publications).isEqualTo(1);
        assertThat(performer.perform(call(LATER_KEY, Map.of("reply", nativeId, "part", "n7", "text", "x"))))
                .isEqualTo(new Performed.Refused("The comment has no such part."));
    }

    @Test
    void shouldRemoveOnePartOrAllAndEmptyATextThatCannotBeDeleted() {
        String nativeId = posted();
        tool.undeletable = "R1";
        var performer = comments.remove(IntegrationKind.GITHUB, replies);

        var one = call(LATER_KEY, Map.of("reply", nativeId, "part", "n1"));
        assertThat(performer.perform(one)).isEqualTo(new Performed.Done("parts n1=R3"));
        assertThat(tool.texts).containsOnlyKeys("R1", "R2");

        var all = call(LATER_KEY, Map.of("reply", nativeId));
        assertThat(performer.find(all)).isEqualTo(new Found.Absent());
        assertThat(performer.perform(all)).isEqualTo(new Performed.Done(nativeId));
        assertThat(tool.texts).containsOnlyKeys("R1");
        assertThat(tool.texts.get("R1"))
                .startsWith("This feedback was withdrawn.")
                .doesNotContain("Two remarks.", ScmCommentFormatter.PROVENANCE);
        assertThat(performer.find(all)).isEqualTo(new Found.Present(nativeId));
    }

    @Test
    void shouldGiveAReplyInAThreadToTheThreadActions() {
        var reply = call(LATER_KEY, Map.of("reply", "1000", "text", "x"));
        lenient().when(replies.perform(any())).thenReturn(new Performed.Done("1000"));

        assertThat(comments.edit(IntegrationKind.GITHUB, replies).perform(reply))
                .isEqualTo(new Performed.Done("1000"));
        assertThat(comments.remove(IntegrationKind.GITHUB, replies).perform(reply))
                .isEqualTo(new Performed.Done("1000"));
        assertThat(tool.texts).isEmpty();
    }

    @Test
    void shouldAllowNothingOnAServerWithoutAWriterOfTheTool() {
        assertThat(post().allowed(PULL_REQUEST, Account.APP)).isEqualTo(Allowed.YES);
        assertThat(comments.post(IntegrationKind.GITLAB).allowed(PULL_REQUEST, Account.APP))
                .isInstanceOf(Allowed.No.class);
    }

    private static final class MemoryWriter implements InlineCommentWriter {
        final Map<String, String> texts = new LinkedHashMap<>();
        int publications;
        LiveHead head = LiveHead.CURRENT;
        boolean loseAnswer;
        boolean heldBeforeStaging;
        boolean heldAfterStaging;

        @Nullable
        String foreign;

        @Nullable
        CopyNotSentReason notSent;

        @Nullable
        String undeletable;

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public LiveHead liveHead(CommentTarget target) {
            assertThat(target.reachable().reviewedHead()).isEqualTo(HEAD);
            assertThat(target.item().itemId()).isEqualTo(5L);
            return head;
        }

        @Override
        public CopyWriteResult postPackage(CommentTarget target, CommentBatch batch, CopyWriteFence fence) {
            if (notSent != null) return batch.notSent(notSent);
            if (heldBeforeStaging) throw new OutboundEgressSuppressedException("test");
            assertThat(fence.beforeCreate(batch.copyIds(), List.of())).isTrue();
            if (heldAfterStaging) throw new OutboundEgressSuppressedException("test");
            if (!fence.beforeNotify()) return batch.notSent(CopyNotSentReason.DRAFTS_DISCARDED);
            publications++;
            var footer = ScmFeedbackFixtures.formatter().footer(target.item());
            texts.put("R1", footer.summary(Objects.requireNonNull(batch.summary())));
            for (var note : batch.notes())
                texts.put(
                        "R" + (texts.size() + 1),
                        footer.appendLineNotePrompt(note.body()) + "\n"
                                + ScmCommentFormatter.provenanceLine(note.provenance()) + note.writeMarker());
            return loseAnswer ? batch.attempted() : CopyWriteResult.of(findPosted(target, batch));
        }

        @Override
        public List<CopyReceipt> findPosted(CommentTarget target, CommentBatch batch) {
            Map<UUID, String> markers = new LinkedHashMap<>();
            var summary = Objects.requireNonNull(batch.summary());
            markers.put(summary.copyId(), Objects.requireNonNull(summary.writeMarker()));
            batch.notes().forEach(note -> markers.put(note.copyId(), note.writeMarker()));
            List<CopyReceipt> found = new ArrayList<>();
            markers.forEach((id, marker) -> texts.forEach((ref, text) -> {
                if (text.contains(marker))
                    found.add(new CopyReceipt(id, CopyDisposition.POSTED, ref, null, true, null));
            }));
            return found;
        }

        @Override
        public List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> changeWords(
                CommentTarget target, List<CopyReceipt> copies, UnaryOperator<String> words) {
            return copies.stream()
                    .map(copy -> {
                        String ref = Objects.requireNonNull(copy.externalRef());
                        return texts.computeIfPresent(ref, (_, text) -> words.apply(text)) == null
                                ? CopyUpdateReceipt.gone(copy.copyId(), "gone")
                                : new CopyUpdateReceipt(copy.copyId(), CopyUpdateKind.EDITED, ref, null, null);
                    })
                    .toList();
        }

        @Override
        public Optional<String> words(CommentTarget target, CopyReceipt copy) {
            return Optional.ofNullable(texts.get(Objects.requireNonNull(copy.externalRef())));
        }

        @Override
        public List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies) {
            return copies.stream()
                    .map(copy -> {
                        String ref = Objects.requireNonNull(copy.externalRef());
                        if (ref.equals(foreign)) return CopyUpdateReceipt.writtenByAnotherAccount(copy.copyId());
                        if (ref.equals(undeletable))
                            return new CopyUpdateReceipt(copy.copyId(), CopyUpdateKind.UNSUPPORTED, ref, null, "kept");
                        texts.remove(ref);
                        return CopyUpdateReceipt.gone(copy.copyId(), "deleted");
                    })
                    .toList();
        }
    }
}
