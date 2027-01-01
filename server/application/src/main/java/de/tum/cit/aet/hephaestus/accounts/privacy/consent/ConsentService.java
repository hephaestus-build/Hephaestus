package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import de.tum.cit.aet.hephaestus.accounts.account.access.NoticeRequiredException;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Consent decisions belong to an account, not a workspace")
public class ConsentService implements ResearchParticipationQuery {

    /**
     * The version of the wording on the first-login screen. That screen is in the webapp, published in
     * a signed release and immutable in git, so this is a pointer into that history rather than a row
     * anyone could edit afterwards. The webapp holds the same constant beside the words and refuses to
     * render the form when the two disagree. A wording change must update both constants and review
     * {@link #ACCEPTED_NOTICE_VERSIONS}, including the current version.
     */
    static final String WORDING_VERSION = "2026-12-28";

    // Removing survey answers narrows the 2026-10-04 scope. Only wordings reviewed to cover the
    // retained purposes belong here. 2026-12-28 only puts a short text in the settings before the same
    // full text. A later version must not automatically inherit these grants.
    private static final Set<String> ACCEPTED_NOTICE_VERSIONS = Set.of("2026-10-04", "2026-10-31", "2026-12-28");

    private final PrivacyJournal journal;
    private final ConsentDecisionRepository decisionRepository;
    private final AccountRepository accountRepository;
    private final ConsentProperties properties;

    public ConsentService(
            ConsentDecisionRepository decisionRepository,
            AccountRepository accountRepository,
            ConsentProperties properties,
            PrivacyJournal journal) {
        this.journal = journal;
        this.decisionRepository = decisionRepository;
        this.accountRepository = accountRepository;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public ConsentStatusDTO status(Long accountId) {
        return currentStatus(accountId);
    }

    private ConsentStatusDTO currentStatus(Long accountId) {
        return new ConsentStatusDTO(
                WORDING_VERSION,
                isCurrentNoticeCompleted(accountId),
                researchAuthorised(accountId),
                properties.researchProgramme());
    }

    @Transactional(readOnly = true)
    public boolean hasCompletedCurrentNotice(Long accountId) {
        return isCurrentNoticeCompleted(accountId);
    }

    /**
     * Setup is done when the accepted wording covers the current scope and, where a study is configured,
     * the research question has an answer — granted or refused — for the organisation currently named.
     *
     * <p>The research half reads the same latest decision as {@link #researchAuthorised(Long)} rather
     * than asking whether such a row exists anywhere: an account that answered A, then B, then found
     * itself back on A would otherwise be let through on a superseded row while participation, which
     * reads the latest, said the opposite.
     */
    private boolean isCurrentNoticeCompleted(Long accountId) {
        if (!decisionRepository.hasAcceptedNotice(accountId, ACCEPTED_NOTICE_VERSIONS)) {
            return false;
        }
        if (properties.researchProgramme() == null) {
            return true;
        }
        ConsentDecision latest = latest(accountId, ConsentDecision.Purpose.RESEARCH_PARTICIPATION);
        return latest != null && coversCurrentResearchScope(latest);
    }

    @Transactional
    public ConsentStatusDTO completeFirstLogin(Long accountId, FirstLoginConsentDTO request) {
        requireCurrentNotice(request.noticeVersion(), request.researchOrganization());
        if (!request.termsAccepted()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Accept the terms to use Hephaestus.");
        }
        String organisation = properties.researchProgramme();
        if (organisation != null && request.participateInResearch() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Answer the research question to continue.");
        }
        if (organisation == null && request.participateInResearch() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This instance does not run a research program.");
        }
        Account account = requireAccountForUpdate(accountId);
        if (!hasGrantForCurrentScope(accountId, ConsentDecision.Purpose.TERMS_ACCEPTANCE)) {
            append(
                    account,
                    ConsentDecision.Purpose.TERMS_ACCEPTANCE,
                    true,
                    ConsentDecision.Mechanism.FIRST_LOGIN_INTERSTITIAL);
        }
        if (!hasGrantForCurrentScope(accountId, ConsentDecision.Purpose.PRIVACY_NOTICE_ACKNOWLEDGEMENT)) {
            append(
                    account,
                    ConsentDecision.Purpose.PRIVACY_NOTICE_ACKNOWLEDGEMENT,
                    true,
                    ConsentDecision.Mechanism.FIRST_LOGIN_INTERSTITIAL);
        }
        Boolean answer = request.participateInResearch();
        if (answer != null && organisation != null) {
            appendResearchIfChanged(
                    account, accountId, answer, organisation, ConsentDecision.Mechanism.FIRST_LOGIN_INTERSTITIAL);
        }
        decisionRepository.flush();
        return currentStatus(accountId);
    }

    @Transactional
    public ConsentStatusDTO setResearchParticipation(Long accountId, ResearchConsentDTO request) {
        String organisation = properties.researchProgramme();
        if (organisation == null) {
            // Participation is already false for every account while no study is configured, so there
            // is nothing here to grant and nothing left to withdraw.
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This instance does not run a research program.");
        }
        requireCurrentNotice(request.noticeVersion(), request.researchOrganization());
        if (!isCurrentNoticeCompleted(accountId)) {
            throw new NoticeRequiredException();
        }
        Account account = requireAccountForUpdate(accountId);
        appendResearchIfChanged(
                account, accountId, request.granted(), organisation, ConsentDecision.Mechanism.ACCOUNT_SETTINGS);
        decisionRepository.flush();
        return currentStatus(accountId);
    }

    @Override
    public Optional<String> researchOrganization() {
        return Optional.ofNullable(properties.researchProgramme());
    }

    /**
     * Whether research processing is authorised right now. A grant given to a study that has since
     * been switched off, or handed to a different organisation, is history rather than permission:
     * the latest decision must cover the retained scope and name the current organisation.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean participates(long accountId) {
        return researchAuthorised(accountId);
    }

    @Override
    public Optional<ResearchQuestion> currentQuestion() {
        String organisation = properties.researchProgramme();
        return organisation == null
                ? Optional.empty()
                : Optional.of(new ResearchQuestion(WORDING_VERSION, organisation));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> currentGrants(Collection<Long> accountIds) {
        List<Long> ids = sorted(accountIds);
        if (ids.isEmpty() || properties.researchProgramme() == null) {
            return Map.of();
        }
        return grants(ids, accountRepository.findStatuses(ids));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Long> lockCurrentGrants(Collection<Long> accountIds) {
        List<Long> ids = sorted(accountIds);
        if (ids.isEmpty() || properties.researchProgramme() == null) {
            return Map.of();
        }
        // The account rows first, as every consent write and purge takes them: the ledger read below
        // then sees each of their decisions either committed or not yet begun.
        return grants(ids, accountRepository.lockStatusesForShare(ids));
    }

    /** The latest decision per account is the same row {@link #latest} picks, and the same rule authorises it. */
    private Map<Long, Long> grants(List<Long> ids, List<AccountRepository.AccountStatusRow> statuses) {
        Set<Long> active = statuses.stream()
                .filter(row -> Account.Status.ACTIVE.name().equals(row.getStatus()))
                .map(AccountRepository.AccountStatusRow::getId)
                .collect(Collectors.toSet());
        Map<Long, Long> grants = new HashMap<>();
        history(ids).forEach((accountId, decisions) -> {
            ConsentDecision latest = decisions.getFirst();
            if (active.contains(accountId) && latest.isGranted() && coversCurrentResearchScope(latest)) {
                grants.put(accountId, Objects.requireNonNull(latest.getId()));
            }
        });
        return Map.copyOf(grants);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, GrantStanding> grantStandings(Map<Long, Long> grantDecisionIds) {
        List<Long> ids = sorted(grantDecisionIds.keySet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> statuses = accountRepository.findStatuses(ids).stream()
                .collect(Collectors.toMap(
                        AccountRepository.AccountStatusRow::getId, AccountRepository.AccountStatusRow::getStatus));
        Map<Long, List<ConsentDecision>> history = history(ids);
        Map<Long, GrantStanding> standings = new HashMap<>();
        for (Long accountId : ids) {
            standings.put(
                    accountId,
                    standing(
                            statuses.get(accountId),
                            history.getOrDefault(accountId, List.of()),
                            Objects.requireNonNull(grantDecisionIds.get(accountId))));
        }
        return Map.copyOf(standings);
    }

    private GrantStanding standing(@Nullable String status, List<ConsentDecision> newestFirst, Long grantId) {
        if (status == null
                || Account.Status.DELETING.name().equals(status)
                || Account.Status.DELETED.name().equals(status)) {
            return GrantStanding.ACCOUNT_ERASED;
        }
        int position = -1;
        for (int i = 0; i < newestFirst.size(); i++) {
            if (grantId.equals(newestFirst.get(i).getId())) {
                position = i;
                break;
            }
        }
        if (position < 0) {
            // Erasure unlinks the account's ledger rows; a grant no longer on the account is one of them.
            return GrantStanding.ACCOUNT_ERASED;
        }
        List<ConsentDecision> later = newestFirst.subList(0, position);
        if (later.stream().anyMatch(decision -> !decision.isGranted())) {
            return GrantStanding.WITHDRAWN;
        }
        if (!later.isEmpty()) {
            return GrantStanding.SUPERSEDED;
        }
        if (!coversCurrentResearchScope(newestFirst.get(position))) {
            return GrantStanding.QUESTION_CHANGED;
        }
        return Account.Status.ACTIVE.name().equals(status) ? GrantStanding.CURRENT : GrantStanding.ACCOUNT_INACTIVE;
    }

    /** Research decisions per account, newest first, in one read. */
    private Map<Long, List<ConsentDecision>> history(List<Long> ids) {
        Map<Long, List<ConsentDecision>> history = new LinkedHashMap<>();
        for (ConsentDecision decision :
                decisionRepository.findHistoryNewestFirst(ids, ConsentDecision.Purpose.RESEARCH_PARTICIPATION)) {
            Long accountId = Objects.requireNonNull(decision.getAccount()).getId();
            history.computeIfAbsent(accountId, ignored -> new ArrayList<>()).add(decision);
        }
        return history;
    }

    private static List<Long> sorted(Collection<Long> ids) {
        return List.copyOf(new TreeSet<>(ids));
    }

    private boolean researchAuthorised(Long accountId) {
        if (properties.researchProgramme() == null) {
            return false;
        }
        ConsentDecision latest = latest(accountId, ConsentDecision.Purpose.RESEARCH_PARTICIPATION);
        return latest != null && latest.isGranted() && coversCurrentResearchScope(latest);
    }

    /**
     * Appends when the answer or covered scope changes. Repeating an answer that already covers the
     * retained scope writes nothing, including when the displayed wording has narrowed.
     */
    private void appendResearchIfChanged(
            Account account,
            Long accountId,
            boolean granted,
            String organisation,
            ConsentDecision.Mechanism mechanism) {
        ConsentDecision current = latest(accountId, ConsentDecision.Purpose.RESEARCH_PARTICIPATION);
        if (!granted && current != null && !current.isGranted() && coversCurrentResearchScope(current)) {
            journal.confirmPending(PrivacyJournalKind.CONSENT_WITHDRAWN, Map.of("accountId", accountId));
        }
        if (current == null || !coversCurrentResearchScope(current) || current.isGranted() != granted) {
            decisionRepository.save(new ConsentDecision(
                    account,
                    ConsentDecision.Purpose.RESEARCH_PARTICIPATION,
                    granted,
                    mechanism,
                    WORDING_VERSION,
                    organisation));
            if (!granted && current != null && current.isGranted()) {
                journal.record(
                        PrivacyJournalKind.CONSENT_WITHDRAWN,
                        Map.of("accountId", accountId, "consentId", Objects.requireNonNull(current.getId())));
            }
        }
    }

    /** Rejects a submission that answers a question this instance is no longer putting. */
    private void requireCurrentNotice(String noticeVersion, @Nullable String researchOrganization) {
        if (!WORDING_VERSION.equals(noticeVersion)
                || !Objects.equals(properties.researchProgramme(), researchOrganization)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The transparency notice has changed. Review it again.");
        }
    }

    private Account requireAccountForUpdate(Long accountId) {
        return accountRepository
                .findByIdForUpdate(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "The account was not found."));
    }

    private boolean hasGrantForCurrentScope(Long accountId, ConsentDecision.Purpose purpose) {
        ConsentDecision decision = latest(accountId, purpose);
        return decision != null && decision.isGranted() && coversCurrentScope(decision);
    }

    private boolean coversCurrentScope(ConsentDecision decision) {
        return ACCEPTED_NOTICE_VERSIONS.contains(decision.getNoticeVersion());
    }

    /** The wording covers the retained scope and names the same organisation. */
    private boolean coversCurrentResearchScope(ConsentDecision decision) {
        return coversCurrentScope(decision)
                && Objects.equals(properties.researchProgramme(), decision.getResearchOrganization());
    }

    private @Nullable ConsentDecision latest(Long accountId, ConsentDecision.Purpose purpose) {
        return decisionRepository
                .findFirstByAccountIdAndPurposeOrderByOccurredAtDescIdDesc(accountId, purpose)
                .orElse(null);
    }

    private void append(
            Account account, ConsentDecision.Purpose purpose, boolean granted, ConsentDecision.Mechanism mechanism) {
        decisionRepository.save(new ConsentDecision(account, purpose, granted, mechanism, WORDING_VERSION, null));
    }

    public record ConsentStatusDTO(
            @Schema(description = "Version of the first-login wording the client must be rendering") @NonNull
            String noticeVersion,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean completed,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean participateInResearch,

            @Schema(
                    description =
                            "Organization that runs the optional research program, or null when this instance runs"
                                    + " none")
            @Nullable
            String researchOrganization) {}

    public record FirstLoginConsentDTO(
            @NonNull String noticeVersion,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean termsAccepted,

            @Schema(description = "Required when the instance names a research organization, omitted otherwise")
            @Nullable
            Boolean participateInResearch,

            @Schema(description = "The organization the research question named on screen; omitted when it asked none")
            @Nullable
            String researchOrganization) {
        public FirstLoginConsentDTO {
            Objects.requireNonNull(noticeVersion, "noticeVersion");
        }
    }

    public record ResearchConsentDTO(
            @NonNull String noticeVersion,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean granted,

            @Schema(description = "The organization this control named on screen") @Nullable
            String researchOrganization) {
        public ResearchConsentDTO {
            Objects.requireNonNull(noticeVersion, "noticeVersion");
        }
    }
}
