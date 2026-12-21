package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceRef;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Everything that a question outside a workspace reads, in the prepare's transaction: the person's goal, the question,
 * and the messages of their own place before it, newest first. Each one is recorded as the attempt's basis before it
 * leaves. An earlier answer that rests on a goal which the person forgot since is left out, so the goal's words reach no
 * model again.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalPlaceReads {
    /** At most this many earlier messages. The packet leaves out each one that does not fit the model's window. */
    static final int EARLIER = 40;

    private final MentorAppQuestionRepository questions;
    private final PersonalTurnCommitments commitments;
    private final MentorAttemptBasisRecorder basis;

    /** The packet's items; none when the question was deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ContextPacket.Item> items(MentorRequest request, MentorAttempt attempt, long account) {
        // The commitments' read starts the attempt's record again, so it goes first. The goal's edge comes first too:
        // the read compares the goal of each earlier answer with it.
        var items = new ArrayList<>(commitments.items(account, attempt.getId()));
        var read = questions.read(account, request.getId(), attempt.getId(), EARLIER);
        if (read.isEmpty() || !read.getFirst().requestId().equals(request.getId())) return List.of();
        basis.record(
                attempt,
                read.stream()
                        .map(message ->
                                new BasisEdge(BasisKind.MESSAGE, message.id().toString(), null, message.createdAt()))
                        .toList());
        var scope = new SourceScope.Account(account);
        UUID asked = read.getFirst().id();
        for (var message : read) {
            boolean question = message.id().equals(asked);
            items.add(new ContextPacket.Item(
                    question ? ContextPacket.Section.INPUT : ContextPacket.Section.PLACE,
                    message.role(),
                    new SourceRef("message", message.id().toString(), MentorIntake.APP_REVISION, scope),
                    question,
                    message.text()));
        }
        return List.copyOf(items);
    }
}
