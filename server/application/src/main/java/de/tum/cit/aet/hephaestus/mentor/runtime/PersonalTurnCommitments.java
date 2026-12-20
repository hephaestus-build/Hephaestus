package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.CommitmentItem;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCommitments;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fills a personal turn's commitments section in the prepare transaction. Each claim of the attempt reads again, so what
 * an earlier claim recorded goes first: after a prepare, the attempt's basis names only what that claim read. The
 * reader returns the owner's records in their fixed order, and the packet keeps that order, so a budget cut drops the
 * last ones first. An item whose edge this transaction did not record never enters the packet.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalTurnCommitments {
    // MENTOR-B's reader may be absent; without it, the section stays empty.
    private final ObjectProvider<PersonalCommitments> commitments;
    private final MentorAttemptBasisRecorder basis;

    @Transactional(propagation = Propagation.MANDATORY)
    public List<ContextPacket.Item> items(long account, UUID attempt) {
        basis.startPersonalRead(attempt);
        PersonalCommitments reader = commitments.getIfAvailable();
        if (reader == null) return List.of();
        return reader.forTurn(account, attempt).stream()
                .filter(item -> recorded(attempt, item))
                .map(item -> new ContextPacket.Item(
                        ContextPacket.Section.COMMITMENTS,
                        ContextPacket.Role.PERSON,
                        item.ref(),
                        item.pinned(),
                        item.text()))
                .toList();
    }

    private boolean recorded(UUID attempt, CommitmentItem item) {
        return kindOf(item.ref().kind())
                .filter(kind -> MentorAttemptBasisWrites.recorded(
                        attempt, kind, item.ref().id(), item.ref().revision()))
                .isPresent();
    }

    private static Optional<BasisKind> kindOf(String sourceKind) {
        String name = sourceKind.toUpperCase(Locale.ROOT);
        return Arrays.stream(BasisKind.values())
                .filter(kind -> kind.name().equals(name))
                .findFirst();
    }
}
