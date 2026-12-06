package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the mentor's answer to a person's request as the request's answer message, in the commit's transaction and
 * before the answer's effect, whose proof renders the answer from it. The answer goes into the place where the person
 * asked: an app question's place, which its intake created, or the Slack DM or DM thread of the question's audience,
 * which the first answer there creates. A Slack question's words stay in the Slack store, so a Slack answer has no
 * parent message.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAnswers {
    private final MentorPlaceRepository places;
    private final MentorAnswerRepository answers;

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(MentorRequest request, String text) {
        long account = Objects.requireNonNull(request.getAccountId());
        UUID place = switch (Objects.requireNonNull(request.getAudienceTransport())) {
            case APP -> UUID.fromString(Objects.requireNonNull(request.getAudienceContainerId()));
            case SLACK -> slackPlace(account, request);
        };
        // The place's row lock orders the place's messages, and its next number is the answer's.
        long seq = places.nextSeq(account, place);
        if (answers.insert(UUID.randomUUID(), account, place, request.getId(), seq, text) != 1) {
            throw new IllegalStateException("The request " + request.getId() + " did not take its answer");
        }
    }

    /** Two answers that race for a new place both find the one that the first insert created. */
    private UUID slackPlace(long account, MentorRequest request) {
        @Nullable String root = request.getAudienceThreadRoot();
        String kind = (root == null ? MentorPlace.Kind.SLACK_DM : MentorPlace.Kind.SLACK_DM_THREAD).name();
        long workspace = Objects.requireNonNull(request.getScopeWorkspaceId());
        long binding = Objects.requireNonNull(request.getAudienceConnectionId());
        String container = Objects.requireNonNull(request.getAudienceContainerId());
        var place = new MentorPlaceRepository.SlackPlace(account, kind, workspace, binding, container, root);
        var _ = places.insertSlack(UUID.randomUUID(), place);
        return places.findSlack(place)
                .orElseThrow(() -> new IllegalStateException("The request " + request.getId() + " has no Slack place"));
    }
}
