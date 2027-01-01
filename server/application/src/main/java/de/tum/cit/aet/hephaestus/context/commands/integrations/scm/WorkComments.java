package de.tum.cit.aet.hephaestus.context.commands.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionNote;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.declared.NativeParts;
import de.tum.cit.aet.hephaestus.context.commands.declared.NativeParts.Part;
import de.tum.cit.aet.hephaestus.context.commands.declared.ToolRefusals;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A comment of a session on a pull request or a merge request: a summary, notes on places in the changed files, or both.
 * The writer of the tool publishes them with one call, so the work gets one notification. Each text is one part of the
 * action: {@code summary}, then {@code n0}, {@code n1} and so on in the order of the notes.
 */
@Component
@RequiredArgsConstructor
public class WorkComments {
    public static final String SUMMARY = "summary";

    private static final Duration SOON = Duration.ofMinutes(1);

    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");
    private static final Pattern COMMENT = Pattern.compile("[1-9][0-9]{0,17}");

    private static final String NO_WRITER = "This server does not write comments of this tool.";
    private static final String UNREACHABLE = "The workspace cannot reach the work now.";
    private static final String GONE = "The comment is no longer on the work.";

    private final RepositoryActions actions;
    private final ActiveConnections connections;
    private final ObjectProvider<InlineCommentWriter> writers;
    private final ObjectProvider<ActionTargets> targets;
    private final ScmCommentFormatter formatter;
    private final ObjectMapper mapper;
    private final Clock clock;

    /** The texts of one action with the name of each. */
    private record Batch(CommentBatch texts, Map<UUID, String> parts) {
        NativeParts written(List<CopyReceipt> receipts) {
            Map<UUID, String> refs = receipts.stream()
                    .filter(CopyReceipt::acknowledged)
                    .collect(Collectors.toMap(
                            CopyReceipt::copyId, receipt -> Objects.requireNonNull(receipt.externalRef())));
            return new NativeParts(parts.entrySet().stream()
                    .map(part -> new Part(part.getValue(), refs.get(part.getKey())))
                    .toList());
        }
    }

    /** What a proposal holds that no comment can be made of. */
    private static final class Invalid extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        Invalid(String reason) {
            super(reason);
        }
    }

    /** Posts the comment. */
    public ActionPerformer post(IntegrationKind tool) {
        return new Performer(tool) {
            @Override
            public Allowed allowed(Target target, Account as) {
                return installed(tool).isEmpty() ? new Allowed.No(NO_WRITER) : super.allowed(target, as);
            }

            @Override
            public Performed perform(Call call) {
                return perform(call, () -> true);
            }

            @Override
            public Performed perform(Call call, BooleanSupplier mayPublish) {
                return guarded(() -> publish(tool, call, mayPublish));
            }

            @Override
            public Found find(Call call) {
                var target = target(tool, call).orElse(null);
                if (target == null) return new Found.Unknown();
                var batch = batch(call);
                var receipts = writer(tool).findPosted(target, batch.texts());
                if (receipts == null || receipts.stream().anyMatch(CopyReceipt::unconfirmed))
                    return new Found.Unknown();
                return receipts.isEmpty()
                        ? new Found.Absent()
                        : new Found.Present(batch.written(receipts).nativeId());
            }
        };
    }

    /**
     * Writes other words into one part of a comment.
     *
     * @param replies edits a comment that has no parts
     */
    public ActionPerformer edit(IntegrationKind tool, ActionPerformer replies) {
        return new Performer(tool) {
            @Override
            public Performed perform(Call call) {
                var parts = NativeParts.of(call.input("reply")).orElse(null);
                return parts == null ? replies.perform(call) : guarded(() -> change(tool, call, parts));
            }

            @Override
            public Found find(Call call) {
                var parts = NativeParts.of(call.input("reply")).orElse(null);
                if (parts == null) return replies.find(call);
                var part = edited(call, parts).orElse(null);
                var target = target(tool, call).orElse(null);
                if (part == null || target == null) return new Found.Unknown();
                return writer(tool)
                                .words(target, receipt(part))
                                .filter(words ->
                                        ScmCommentFormatter.carries(words, DeliveryKeys.actionMarker(call.key())))
                                .isPresent()
                        ? new Found.Present(new NativeParts(List.of(part)).nativeId())
                        : new Found.Absent();
            }
        };
    }

    /**
     * Takes one part of a comment away, or all of them. A text that the tool cannot delete, as the text of a submitted
     * GitHub review, loses its words.
     *
     * @param replies removes a comment that has no parts
     */
    public ActionPerformer remove(IntegrationKind tool, ActionPerformer replies) {
        return new Performer(tool) {
            @Override
            public Performed perform(Call call) {
                var parts = NativeParts.of(call.input("reply")).orElse(null);
                return parts == null ? replies.perform(call) : guarded(() -> takeAway(tool, call, parts));
            }

            @Override
            public Found find(Call call) {
                var parts = NativeParts.of(call.input("reply")).orElse(null);
                if (parts == null) return replies.find(call);
                var removed = removed(call, parts);
                var target = target(tool, call).orElse(null);
                if (removed.isEmpty() || target == null) return new Found.Unknown();
                for (Part part : removed) {
                    var words = writer(tool).words(target, receipt(part)).orElse(null);
                    if (words != null && !withdrawn(words)) return new Found.Absent();
                }
                return new Found.Present(new NativeParts(removed).nativeId());
            }
        };
    }

    private Performed publish(IntegrationKind tool, Call call, BooleanSupplier mayPublish) {
        var target = target(tool, call).orElse(null);
        if (target == null) return new Performed.NotWanted(UNREACHABLE);
        var batch = batch(call);
        var writer = writer(tool);
        switch (writer.liveHead(target)) {
            case CURRENT -> {}
            case MOVED -> {
                return new Performed.NotWanted("The work has a newer version than the one that the comment is about.");
            }
            case SOURCE_BRANCH_MISSING -> {
                return new Performed.NotWanted("The branch of the work is gone.");
            }
            case REPLACED -> {
                return new Performed.NotWanted("The work is gone.");
            }
            case RATE_LIMITED, READ_FAILED -> {
                return new Performed.NotNow(SOON);
            }
        }
        // The outbox saved the start of the write before it called this, so only the publication asks again.
        var staging = new AtomicBoolean();
        var stopped = new AtomicBoolean();
        CopyWriteResult result;
        try {
            result = writer.postPackage(target, batch.texts(), new CopyWriteFence() {
                @Override
                public boolean beforeCreate(List<UUID> attempting, List<CopyReceipt> completed) {
                    staging.set(true);
                    return true;
                }

                @Override
                public boolean beforeNotify() {
                    stopped.set(!mayPublish.getAsBoolean());
                    return !stopped.get();
                }
            });
        } catch (OutboundEgressSuppressedException held) {
            // The texts that it prepared can still be in the tool. The lookup before the next write deletes them.
            if (staging.get()) return new Performed.Unknown();
            throw held;
        }
        var receipts = result.receipts();
        if (!receipts.isEmpty() && receipts.stream().allMatch(CopyReceipt::acknowledged))
            return new Performed.Done(batch.written(receipts).nativeId());
        if (receipts.isEmpty() || receipts.stream().anyMatch(receipt -> receipt.notSentReason() == null))
            return new Performed.Unknown();
        return notSent(Objects.requireNonNull(receipts.getFirst().notSentReason()), stopped.get());
    }

    /**
     * The writer gives one reason for the whole package, and then nothing of it is on the work.
     *
     * @param stopped whether Hephaestus itself stopped the publication
     */
    private static Performed notSent(CopyNotSentReason reason, boolean stopped) {
        return switch (reason) {
            case ANCHOR_SIDE_MISSING, ANCHOR_VERSION_MISSING, COMMAND_AMBIGUOUS, COMMAND_INVALID ->
                new Performed.Refused(reason.error());
            case DRAFTS_DISCARDED ->
                stopped
                        ? new Performed.NotNow(SOON)
                        : new Performed.Again(
                                SOON, "The tool did not take all texts of the comment, so none of them is posted.");
            case RATE_LIMITED,
                    REVIEWED_VERSION_UNREADABLE,
                    TARGET_UNAVAILABLE,
                    FENCE_REFUSED,
                    REVIEW_CONFLICT,
                    PENDING_REVIEW_MISSING,
                    DIFF_VERSION_UNAVAILABLE,
                    DISCUSSION_READ_INCOMPLETE,
                    DRAFT_CONFLICT,
                    PREPARATION_FAILED -> new Performed.NotNow(SOON);
        };
    }

    private Performed change(IntegrationKind tool, Call call, NativeParts parts) {
        var part = edited(call, parts).orElse(null);
        if (part == null) return new Performed.Refused("The comment has no such part.");
        var target = target(tool, call).orElse(null);
        if (target == null) return new Performed.Refused(UNREACHABLE);
        var footer = formatter.footer(target.item());
        String text = call.input("text");
        String marker = DeliveryKeys.actionMarker(call.key());
        var changed = writer(tool)
                .changeWords(
                        target,
                        List.of(receipt(part)),
                        posted ->
                                footer.edited(posted, text, part.name().equals(SUMMARY), marker, call.record("text")));
        return outcome(changed, false, List.of(part));
    }

    private Performed takeAway(IntegrationKind tool, Call call, NativeParts parts) {
        var removed = removed(call, parts);
        if (removed.isEmpty()) return new Performed.Refused("The comment has no such part.");
        var target = target(tool, call).orElse(null);
        if (target == null) return new Performed.Refused(UNREACHABLE);
        var writer = writer(tool);
        List<CopyUpdateReceipt> receipts = new ArrayList<>();
        for (Part part : removed) {
            try {
                receipts.addAll(takeAway(writer, target, part));
            } catch (RuntimeException failure) {
                if (receipts.isEmpty()) throw failure;
                return new Performed.Unknown();
            }
        }
        var outcome = outcome(receipts, true, removed);
        // A part is gone already, so the next attempt reads and removes the rest.
        boolean some = receipts.stream()
                .anyMatch(receipt -> receipt.kind() == CopyUpdateKind.GONE || receipt.kind() == CopyUpdateKind.EDITED);
        return some && !(outcome instanceof Performed.Done) ? new Performed.Unknown() : outcome;
    }

    private static List<CopyUpdateReceipt> takeAway(InlineCommentWriter writer, CommentTarget target, Part part) {
        var copy = List.of(receipt(part));
        var deleted = writer.delete(target, copy);
        return deleted.stream().anyMatch(receipt -> receipt.kind() == CopyUpdateKind.UNSUPPORTED)
                ? writer.changeWords(target, copy, ScmCommentFormatter::withdrawnCopyBody)
                : deleted;
    }

    /** @param goneIsDone whether a comment that is no longer there is what the action wants */
    private static Performed outcome(List<CopyUpdateReceipt> receipts, boolean goneIsDone, List<Part> parts) {
        var kinds = receipts.stream().map(CopyUpdateReceipt::kind).toList();
        if (kinds.contains(CopyUpdateKind.TRANSIENT)) return new Performed.Unknown();
        if (kinds.contains(CopyUpdateKind.LIMITED)) return new Performed.NotNow(SOON);
        if (kinds.contains(CopyUpdateKind.WRITTEN_BY_ANOTHER_ACCOUNT))
            return new Performed.Refused("Another account wrote the comment.");
        if (kinds.contains(CopyUpdateKind.UNSUPPORTED))
            return new Performed.Refused("The tool does not let Hephaestus change the comment.");
        if (!goneIsDone && kinds.contains(CopyUpdateKind.GONE)) return new Performed.Refused(GONE);
        return new Performed.Done(new NativeParts(parts).nativeId());
    }

    private static Optional<Part> edited(Call call, NativeParts parts) {
        String name = call.optional("part");
        return parts.posted(name == null ? SUMMARY : name);
    }

    private static List<Part> removed(Call call, NativeParts parts) {
        String name = call.optional("part");
        return name == null ? parts.posted() : parts.posted(name).stream().toList();
    }

    private static boolean withdrawn(String words) {
        return ScmCommentFormatter.withdrawnCopyBody(words).equals(words.strip());
    }

    private static CopyReceipt receipt(Part part) {
        return new CopyReceipt(id(part.name()), CopyDisposition.POSTED, part.ref(), null, true, null);
    }

    private static UUID id(String part) {
        return UUID.nameUUIDFromBytes(part.getBytes(StandardCharsets.UTF_8));
    }

    private Batch batch(Call call) {
        Map<UUID, String> parts = new LinkedHashMap<>();
        String text = call.optional("text");
        SummaryComment summary = null;
        if (text != null) {
            parts.put(id(SUMMARY), SUMMARY);
            summary = new SummaryComment(
                    id(SUMMARY),
                    text,
                    call.key() + ":" + SUMMARY,
                    DeliveryKeys.actionMarker(call.key(), SUMMARY),
                    null,
                    call.record("text"));
        }
        List<InlineComment> notes = new ArrayList<>();
        String given = call.optional("notes");
        for (ActionNote note : given == null ? List.<ActionNote>of() : ActionNote.read(mapper, given)) {
            String name = "n" + notes.size();
            String provenance = call.record(Call.note("notes", notes.size()));
            parts.put(id(name), name);
            notes.add(new InlineComment(
                    id(name),
                    new CommentAnchor(note.path(), note.start(), note.line(), side(note.side())),
                    note.text(),
                    call.key() + ":" + name,
                    DeliveryKeys.actionMarker(call.key(), name),
                    provenance));
        }
        if (parts.isEmpty()) throw new Invalid("The comment has neither a text nor notes.");
        return new Batch(new CommentBatch(summary, notes), parts);
    }

    private static CommentAnchor.@Nullable Side side(ActionNote.@Nullable Side side) {
        return side == null ? null : side == ActionNote.Side.OLD ? CommentAnchor.Side.OLD : CommentAnchor.Side.NEW;
    }

    private static @Nullable String commit(@Nullable String sha) {
        if (sha != null && !COMMIT.matcher(sha).matches()) throw new Invalid("The id of the commit is not valid.");
        return sha;
    }

    private static @Nullable Long command(@Nullable String comment) {
        if (comment == null) return null;
        if (!COMMENT.matcher(comment).matches()) throw new Invalid("The id of the comment to answer is not valid.");
        return Long.valueOf(comment);
    }

    /** Asks for the place at each write, because a repository can move and a workspace can stop to follow it. */
    private Optional<CommentTarget> target(IntegrationKind tool, Call call) {
        var target = call.target();
        String head = commit(call.optional("head"));
        String base = commit(call.optional("base"));
        Long command = command(call.optional("replyTo"));
        var connection = connections
                .findActive(target.workspaceId(), target.connectionId())
                .filter(active -> active.kind().equals(tool))
                .orElse(null);
        if (connection == null) return Optional.empty();
        return targets.stream()
                .flatMap(work ->
                        work.locate(target.workspaceId(), target.connectionId(), target.kind(), target.item()).stream())
                .findFirst()
                .map(place -> new CommentTarget(
                        new CommentTarget.Item(target.workspaceId(), place.itemId(), target.kind()),
                        new WorkspaceConnectionRef(
                                tool, target.workspaceId(), connection.providerAccountId(), target.connectionId()),
                        new CommentTarget.Version(head == null ? "" : head, base),
                        command,
                        new CommentTarget.Place(place.serverUrl(), place.subject(), place.nativeId(), base, head)));
    }

    private InlineCommentWriter writer(IntegrationKind tool) {
        return installed(tool).orElseThrow(() -> new Invalid(NO_WRITER));
    }

    private Optional<InlineCommentWriter> installed(IntegrationKind tool) {
        return writers.stream().filter(writer -> writer.kind().equals(tool)).findFirst();
    }

    /** What the three actions share: who may act, and what a failure means. */
    @RequiredArgsConstructor
    private abstract class Performer implements ActionPerformer {
        private final IntegrationKind tool;

        @Override
        public Allowed allowed(Target target, Account as) {
            return actions.allowed(tool, target, as);
        }

        Performed guarded(Supplier<Performed> write) {
            try {
                return write.get();
            } catch (Invalid | ActionNote.Malformed invalid) {
                return new Performed.Refused(String.valueOf(invalid.getMessage()));
            } catch (RuntimeException failure) {
                return ToolRefusals.of(tool, failure, clock);
            }
        }
    }
}
