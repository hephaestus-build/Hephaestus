package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.Correction;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingAnnouncements;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeAbout;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDecision;
import de.tum.cit.aet.hephaestus.reviews.disputes.DisputeAuthors;
import de.tum.cit.aet.hephaestus.reviews.disputes.ReviewDisputes;
import de.tum.cit.aet.hephaestus.reviews.disputes.ReviewDisputes.Dispute;
import de.tum.cit.aet.hephaestus.reviews.disputes.ReviewDisputes.Ruling;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeDecisionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewAnswersRepository.Disputed;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a member reads and says about the answers of a review. Who can open the work in its tool can read its review,
 * and each quote opens only where that member can open its own source. It asks the tools, so it holds no transaction.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewAnswersService {
    private static final Set<DisputeAbout> OF_FINDING = Set.of(DisputeAbout.CLAIM, DisputeAbout.EVIDENCE);

    private final ReviewAnswersRepository rows;
    private final ReviewDisputes disputes;
    private final CheckReaders readers;
    private final QuotesInText quotes;
    private final ItemIndexService items;
    private final DisputeAuthors authors;
    private final FindingAnnouncements findings;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** @throws EntityNotFoundException also when the reader cannot open the work, or when nobody can tell */
    public ReviewAnswersDTO read(long workspace, long reader, UUID review) {
        return readers.withQuotes(
                        workspace,
                        reader,
                        access -> rows.item(workspace, review).stream()
                                .filter(access::mayOpen)
                                .findFirst()
                                .map(_ -> rows.answers(workspace, review, reader, access)))
                .orElseThrow(() -> new EntityNotFoundException("Review", review.toString()));
    }

    public UUID dispute(long workspace, long reader, DisputeRequestDTO said) {
        var target = open(workspace, reader, said.target(), () -> rows.disputed(workspace, said.target()));
        if (target.check() == OF_FINDING.contains(said.about())) throw refused("This is not about what you chose.");
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(_ -> {
            authors.hold(reader);
            disputes.dispute(
                    workspace,
                    new Dispute(
                            id,
                            target.check() ? said.target() : null,
                            target.check() ? null : said.target(),
                            said.about().name(),
                            said.reason().strip(),
                            reader,
                            List.of()),
                    clock.instant());
        });
        return id;
    }

    /**
     * Takes back what a person said, until an admin decided. Nobody has to open the work for it: a person who lost the
     * access can still take back their own words.
     */
    public void withdraw(long workspace, long reader, UUID dispute) {
        if (Boolean.TRUE.equals(transactions.execute(_ -> disputes.withdraw(workspace, dispute, reader)))) return;
        if (rows.isOwnDispute(workspace, dispute, reader))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This dispute is already decided.");
        throw new EntityNotFoundException("Dispute", dispute.toString());
    }

    /** Only a workspace admin decides, and only about work that this admin can open. */
    public void decide(long workspace, long admin, UUID dispute, DisputeDecisionRequestDTO said) {
        var target = open(workspace, admin, dispute, () -> rows.ofDispute(workspace, dispute));
        if (target.check() && said.decision() == DisputeDecision.WITHDRAWN)
            throw refused("You can withdraw a Finding. To change an answer, correct it.");
        if (!target.check() && said.decision() == DisputeDecision.CRITERION_UNCLEAR)
            throw refused("You can mark a question as unclear only in a dispute about a Check.");
        var correction = correction(said, target);
        if (correction instanceof Correction.Stated) refuseWithoutTheWholeSentence(workspace, admin, dispute, said);
        var ruling = new Ruling(
                dispute,
                said.decision().name(),
                said.reason().strip(),
                admin,
                correction,
                said.findingVersion(),
                Objects.requireNonNullElse(said.withdrawnFindings(), List.of()));
        try {
            transactions.executeWithoutResult(_ -> {
                authors.hold(admin);
                items.lock(workspace, target.item());
                var now = clock.instant();
                disputes.decide(workspace, ruling, now);
                findings.decided(workspace, target.item(), dispute, now);
            });
        } catch (ReviewDisputes.NotNow changed) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This dispute changed after you opened it. Look at it again.", changed);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "This decision does not fit what it is about.", invalid);
        }
    }

    /** Who does not see all words of a statement cannot say what is wrong in it, and would store the gap. */
    private void refuseWithoutTheWholeSentence(
            long workspace, long admin, UUID dispute, DisputeDecisionRequestDTO said) {
        boolean hidden = readers.withQuotes(
                workspace,
                admin,
                access -> rows.stated(workspace, dispute, said.findingVersion())
                        .filter(stated -> Objects.requireNonNull(
                                        quotes.ofEach(workspace, List.of(stated.version()), access)
                                                .get(stated.version()))
                                .hides(stated.statement()))
                        .isPresent());
        if (hidden)
            throw refused("You can’t correct this Finding, because it quotes work that you can’t open. You can withdraw"
                    + " it or let it stand.");
    }

    private static @Nullable Correction correction(DisputeDecisionRequestDTO said, Disputed target) {
        var answer = said.answer();
        var statement = said.statement();
        var people = said.people();
        boolean corrected = said.decision() == DisputeDecision.CORRECTED;
        if (((answer != null) != (people != null)) != (corrected && target.check())
                || (answer != null && people != null)
                || (statement != null) != (corrected && !target.check()))
            throw refused("Give what is right instead, for a correction only.");
        if (statement != null) {
            if (statement.isBlank() || statement.contains(QuotesInText.HIDDEN))
                throw refused("Write the right sentence.");
            return new Correction.Stated(statement.strip());
        }
        if (people != null) return new Correction.About(people);
        if (answer == null) return null;
        boolean answered = answer.status() == AnswerStatus.ANSWERED;
        if (answered != ((answer.optionKey() != null) != (answer.value() != null))
                || (!answered && answer.optionKey() != null)
                || (answer.total() != null && answer.value() == null)) throw refused("Choose one answer.");
        return new Correction.Answered(
                answer.status().name(),
                answer.status() == AnswerStatus.INCONCLUSIVE ? "NOT_ENOUGH_EVIDENCE" : null,
                answer.optionKey(),
                answer.value(),
                answer.total());
    }

    private Disputed open(long workspace, long reader, UUID id, Supplier<List<Disputed>> find) {
        Optional<Disputed> found = readers.withQuotes(
                workspace,
                reader,
                access -> find.get().stream()
                        .filter(one -> access.mayOpen(one.item()))
                        .findFirst());
        return found.orElseThrow(() -> new EntityNotFoundException("ReviewCheck", id.toString()));
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
