package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVote;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A person's vote on one of the mentor's answers to them. The row exists only while there is a vote, so clearing the
 * vote deletes it. Only the answer's own person votes, so the account is the answer's; the vote goes with its answer.
 * {@link MentorAnswerVotes} writes it.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_answer_vote",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_mentor_answer_vote_answer",
                        columnNames = {"account_id", "answer_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorAnswerVote {
    @Id
    private UUID id;

    private long accountId;

    @Column(nullable = false)
    private UUID answerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AnswerVote vote;

    @Column(nullable = false)
    private Instant updatedAt;
}
