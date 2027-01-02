package de.tum.cit.aet.hephaestus.mentoring.conversations.board;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import java.io.Serial;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes the feedback of a board review, in the transaction that ends its record. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardFeedbackStore {
    private final EntityManager entities;
    private final Clock clock;

    /** @throws SourceGone when a row that the feedback rests on is gone; the caller's transaction must roll back */
    @Transactional(propagation = Propagation.MANDATORY)
    public void write(BoardPost post) {
        var id = UUID.randomUUID();
        entities.persist(new BoardFeedback(id, post, clock.instant()));
        int ordinal = 0;
        for (var source : post.sources())
            entities.persist(new BoardFeedbackSource(id, ordinal++, post.workspaceId(), source));
        try {
            entities.flush();
        } catch (ConstraintViolationException refused) {
            if (refused.getKind() == ConstraintViolationException.ConstraintKind.FOREIGN_KEY)
                throw new SourceGone(refused);
            throw refused;
        }
    }

    /** A Finding or a version of the board went between the read and the write. */
    public static final class SourceGone extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        SourceGone(Throwable cause) {
            super("Board feedback rests on a row that is gone", cause);
        }
    }
}
