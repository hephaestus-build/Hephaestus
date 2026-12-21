package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Answers one leased question that a person asked outside a workspace: prepare, the model call and the commit, each in
 * its own transaction, with none across the call. The call reads the person's goal, the question and the messages before
 * it, and nothing of a workspace. A reply that fails its check gets one more call; after the second the question ends
 * unanswered. The commit stores the answer only while everything that the call read still stands.
 */
@Component
@ConditionalOnAgentRuntime
class PersonalQuestionHandler {
    /** At most this many calls for one claim: the first, and one more when its reply fails the check. */
    static final int CALLS = 2;

    /** How long the lease holds after a call, for the check, a second call and the commit. */
    static final Duration RENEWAL = Duration.ofMinutes(3);

    /**
     * After a passing refusal, such as a full model pool or the provider's rate limit, the lease ends this soon and the
     * next claim asks again: soon after the first claim, and after a minute when the second was refused too. The third
     * is the last ({@link MentorAttempt#MAX_CLAIMS}), so nothing asks after it and the question ends.
     */
    static Duration retryAfter(long claim) {
        return claim == 2 ? Duration.ofMinutes(1) : Duration.ofSeconds(5);
    }

    static final String TOOL = "answer_question";

    /** The longest answer, in code points. The tool's schema names the same number. */
    static final int MAX_ANSWER = 4_000;

    /** The tokens of a call beside the packet: the instructions, the tool and the protocol's own fields. */
    static final int OVERHEAD = 2_048;

    private static final Prompt PROMPT = new Prompt(
            resource("mentor/personal-question-answer.md"), "", resource("mentor/personal-question-answer.tool.json"));

    private final MentorAttempts attempts;
    private final PersonalModelCalls calls;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final MentorCounts counts;

    PersonalQuestionHandler(
            MentorAttempts attempts, PersonalModelCalls calls, ObjectMapper mapper, Clock clock, MeterRegistry meters) {
        this.attempts = attempts;
        this.calls = calls;
        this.mapper = mapper;
        this.clock = clock;
        this.counts = new MentorCounts(meters);
    }

    /** Runs the attempt that {@code lease} holds, outside any transaction, and commits it at most once. */
    CommitResult run(AttemptLease lease) {
        PrepareResult.Prepared prepared;
        switch (attempts.prepare(lease)) {
            case PrepareResult.Prepared ready -> prepared = ready;
            case PrepareResult.Refused refused -> {
                counts.increment(MentorCount.PERSONAL_QUESTION_NOT_ANSWERED);
                return new CommitResult.Settled(refused.end(), refused.request());
            }
            case PrepareResult.Lost _ -> {
                return new CommitResult.Lost();
            }
        }
        // Only a question whose words the runtime holds is answered here; another transport's question has no input.
        if (prepared.packet().stream().noneMatch(item -> item.section() == ContextPacket.Section.INPUT))
            return commit(lease, new Outcome.Failed(Refusal.NOT_ADMITTED));
        PersonalRoute route = prepared.route().personalRoute(lease.accountId());
        int window = route.contextWindowTokens() - route.maxOutputTokens() - OVERHEAD;
        return switch (ContextPacket.assemble(mapper, prepared.packet(), window, ContextPacket::estimatedTokens)) {
            // The question does not fit in the model's window.
            case ContextPacket.TooLarge _ -> commit(lease, new Outcome.Failed(Refusal.LIMITS_CHANGED));
            case ContextPacket.Ready ready -> answer(lease, route, ready);
        };
    }

    private CommitResult answer(AttemptLease lease, PersonalRoute route, ContextPacket.Ready packet) {
        var credential = new PersonalAttemptCredential(
                lease.accountId(), lease.attemptId(), lease.leaseEpoch(), lease.leaseToken(), route);
        var prompt = PROMPT.with(packet.payload());
        Instant deadline = lease.leasedUntil();
        boolean cut = false;
        for (int asked = 0; asked < CALLS; asked++) {
            var reply = calls.ask(credential, deadline, prompt, cut);
            cut = reply instanceof ReviewModelCalls.Answer.Cut;
            if (reply instanceof ReviewModelCalls.Answer.Refused(String reason, boolean ended)) {
                if (ended) return commit(lease, new Outcome.Failed(Refusal.ofCall(reason)));
                var _ = attempts.renew(lease, retryAfter(lease.leaseEpoch()));
                return new CommitResult.Lost();
            }
            if (!attempts.renew(lease, RENEWAL)) return new CommitResult.Lost();
            deadline = clock.instant().plus(RENEWAL);
            if (reply instanceof ReviewModelCalls.Answer.Called(String arguments, String _)) {
                Outcome.@Nullable Answered answered = check(lease, arguments);
                if (answered != null) return commit(lease, answered);
            }
        }
        return commit(lease, new Outcome.Failed(Refusal.ANSWER_INVALID));
    }

    /** The answer of a reply with the exact shape and storable text within the limit, or null. */
    private Outcome.@Nullable Answered check(AttemptLease lease, String arguments) {
        JsonNode reply;
        try {
            reply = mapper.readTree(arguments);
        } catch (JacksonException notJson) {
            return null;
        }
        if (!reply.isObject() || !Set.copyOf(reply.propertyNames()).equals(Set.of("text"))) return null;
        JsonNode text = reply.get("text");
        if (!text.isString()) return null;
        String answer = text.asString().strip();
        if (answer.codePointCount(0, answer.length()) > MAX_ANSWER) return null;
        try {
            return new Outcome.Answered(new BasisRef(lease.attemptId()), answer);
        } catch (IllegalArgumentException refused) {
            return null;
        }
    }

    /** The commit, counted once it ended the attempt. */
    private CommitResult commit(AttemptLease lease, Outcome outcome) {
        var result = attempts.commit(lease, outcome);
        if (result instanceof CommitResult.Settled settled) {
            boolean invalid = outcome instanceof Outcome.Failed(Refusal refusal) && refusal == Refusal.ANSWER_INVALID;
            counts.increment(
                    settled.end() == MentorAttempt.EndReason.ANSWERED
                            ? MentorCount.PERSONAL_QUESTION_ANSWERED
                            : invalid && settled.end() == MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED
                                    ? MentorCount.PERSONAL_QUESTION_ANSWER_INVALID
                                    : MentorCount.PERSONAL_QUESTION_NOT_ANSWERED);
        }
        return result;
    }

    private record Prompt(String system, String input, String toolParameters) implements ReviewModelCalls.ToolPrompt {
        Prompt with(String packet) {
            return new Prompt(system, packet, toolParameters);
        }

        @Override
        public String toolName() {
            return TOOL;
        }

        @Override
        public String toolDescription() {
            return "Answer the person's question.";
        }

        @Override
        public String toString() {
            return "Prompt[tool=" + TOOL + "]";
        }
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
