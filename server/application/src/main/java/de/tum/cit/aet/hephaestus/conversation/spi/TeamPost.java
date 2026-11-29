package de.tum.cit.aet.hephaestus.conversation.spi;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * One message of Hephaestus for the discussion of a team review. A post that no discussion may hold cannot be built.
 *
 * @param requestId what asked for the message: the mentor request, or the event of an ending that opened none
 * @param sources everything that the message rests on, cited or not, each at an ordinal of its own. A citation names a
 *     source by that ordinal. The database redacts the message when a source goes.
 */
public record TeamPost(
        long workspaceId,
        UUID teamId,
        UUID reviewId,
        UUID requestId,
        TeamMessageKind kind,
        Content content,
        List<Source> sources) {

    public TeamPost {
        sources = List.copyOf(sources);
        var ordinals = sources.stream().map(Source::ordinal).collect(Collectors.toSet());
        require(ordinals.size() == sources.size(), "two sources share an ordinal");
        require(kind != TeamMessageKind.MEMBER, "a member's message is not a post of Hephaestus");
        switch (content) {
            case NotComposed() ->
                require(
                        kind == TeamMessageKind.REVIEW_FEEDBACK && sources.isEmpty(),
                        "only review feedback is posted without content, and it rests on nothing");
            case Composed composed -> {
                // Redaction finds a message through its sources, so content without one would outlive what it quotes.
                require(sources.stream().anyMatch(Source::cited), "a composed message cites a source");
                if (kind == TeamMessageKind.ANSWER) {
                    require(
                            sources.stream().anyMatch(source -> source.kind() == TeamMessageSourceKind.MESSAGE),
                            "an answer rests on the question");
                    require(composed.choice() == null && composed.revisits().isEmpty(), "an answer offers no choice");
                }
                var cited = Stream.concat(
                        Stream.ofNullable(composed.choice()).flatMap(choice -> choice.citationOrdinals().stream()),
                        composed.revisits().stream().flatMap(revisit -> revisit.citationOrdinals().stream()));
                require(cited.allMatch(ordinals::contains), "a citation names a source of the message");
            }
        }
    }

    public sealed interface Content {}

    /** Hephaestus wrote nothing for the review: the discussion shows a fixed line. */
    public record NotComposed() implements Content {}

    /**
     * @param body untrusted Markdown
     * @param choice the one choice that the feedback offers, if any
     * @param revisits what the feedback says about earlier decisions of the team
     */
    public record Composed(String body, @Nullable Choice choice, List<Revisit> revisits) implements Content {
        public Composed {
            revisits = List.copyOf(revisits);
            require(!body.isBlank(), "a composed message has a body");
            requireStorable(body);
        }
    }

    /** @param anchor where a cited result points in the work */
    public record Source(
            int ordinal,
            TeamMessageSourceKind kind,
            UUID id,
            String revision,
            Instant at,
            boolean cited,
            @Nullable Anchor anchor) {}

    public record Anchor(UUID snapshotId, String elementId) {}

    /** The database admits the choice only for a problem of the team's own result, which is also a source. */
    public record Choice(
            UUID problemId,
            long practiceId,
            String problemIdentity,
            List<Option> options,
            List<Integer> citationOrdinals) {
        public Choice {
            options = List.copyOf(options);
            citationOrdinals = List.copyOf(citationOrdinals);
            require(options.size() == 2 || options.size() == 3, "a choice offers two or three options");
            requireStorable(problemIdentity);
        }
    }

    public record Option(String id, String text) {
        public Option {
            requireStorable(id);
            requireStorable(text);
        }
    }

    public record Revisit(
            UUID decisionId,
            UUID decisionRecordId,
            Conclusion conclusion,
            String statement,
            List<Integer> citationOrdinals) {
        public Revisit {
            requireStorable(statement);
            citationOrdinals = List.copyOf(citationOrdinals);
        }
    }

    public enum Conclusion {
        CHANGE_SHOWN,
        STILL_UNCERTAIN,
        TRADE_OFF,
        FULLY_EVIDENCED
    }

    /** The database refuses a NUL, and the driver stores another character for an unpaired surrogate. */
    private static void requireStorable(String text) {
        require(
                text.indexOf('\0') < 0 && StandardCharsets.UTF_8.newEncoder().canEncode(text),
                "a message holds only text that is stored as it is");
    }

    private static void require(boolean holds, String rule) {
        if (!holds) throw new IllegalArgumentException(rule);
    }
}
