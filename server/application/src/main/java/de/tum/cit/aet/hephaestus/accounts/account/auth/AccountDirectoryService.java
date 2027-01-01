package de.tum.cit.aet.hephaestus.accounts.account.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.event.AiChoiceChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountStandings;
import de.tum.cit.aet.hephaestus.accounts.account.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** SCM and Outline capture permission checks use account state on the server role. */
@Service
@WorkspaceAgnostic("Account status and choices span all workspaces")
@RequiredArgsConstructor
public class AccountDirectoryService
        implements AccountDirectory,
                AccountIssuanceHolds,
                AccountStandings,
                CommittedConsentQuery,
                People,
                PersonalAiScope {
    /** The zone ids this runtime knows. A stored id can be unknown after a time zone data update. */
    private static final Set<String> KNOWN_ZONES = Set.copyOf(ZoneId.getAvailableZoneIds());

    private final AccountRepository accounts;
    private final IssuedJwtRepository tokens;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final PrivacyJournal journal;

    @Override
    @Transactional(readOnly = true)
    public Optional<AccountView> find(long accountId) {
        return accounts.findById(accountId).map(AccountDirectoryService::view);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Boolean> activeInstanceAdmin(long accountId) {
        return accounts.findActiveInstanceRole(accountId).map(role -> role == Account.AppRole.APP_ADMIN);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Consent> committedConsent(long accountId) {
        return accounts.findCommittedConsent(accountId)
                .map(row -> new Consent(row.getStatus(), row.getAiChoice(), row.getAiPersonalScopeAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, AccountView> findAll(Collection<Long> accountIds) {
        return accounts.findAllById(accountIds).stream()
                .map(AccountDirectoryService::view)
                .collect(Collectors.toUnmodifiableMap(AccountView::id, Function.identity()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Standing> standings(Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Map.of() : standings(accounts.findStandings(accountIds));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Standing> tryHoldStandings(Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Map.of() : standings(accounts.tryLockStandingsForShare(accountIds));
    }

    private static Map<Long, Standing> standings(List<AccountRepository.StandingRow> rows) {
        return rows.stream()
                .collect(Collectors.toUnmodifiableMap(
                        AccountRepository.StandingRow::getId, row -> new Standing(row.getStatus(), row.getAiChoice())));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForRetention(long accountId) {
        return accounts.lockStatusForShare(accountId)
                .map(status -> switch (status) {
                    case "UNCLAIMED", "ACTIVE", "BLOCKED" -> true;
                    default -> false;
                })
                .orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdActiveAccount(long accountId) {
        return accounts.lockStatusForShare(accountId)
                .map(Account.Status.ACTIVE.name()::equals)
                .orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuanceHold tryHoldForIssuance(long accountId) {
        return holdAccount(accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuanceHold tryHoldForIssuance(long accountId, UUID sessionTokenId) {
        var hold = holdAccount(accountId);
        if (hold != IssuanceHold.HELD) return hold;
        return tokens.findActive(
                                sessionTokenId,
                                ControlledClock.operationalClock(clock).instant())
                        .isPresent()
                ? IssuanceHold.HELD
                : IssuanceHold.SESSION_ENDED;
    }

    /** The share lock of every issuance, without waiting; both holds run it in the caller's transaction. */
    private IssuanceHold holdAccount(long accountId) {
        var status = accounts.tryLockStatusForShare(accountId);
        if (status.isEmpty())
            return accounts.existsById(accountId) ? IssuanceHold.BUSY : IssuanceHold.ACCOUNT_NOT_ACTIVE;
        return Account.Status.ACTIVE.name().equals(status.get()) ? IssuanceHold.HELD : IssuanceHold.ACCOUNT_NOT_ACTIVE;
    }

    @Override
    @Transactional
    public void setFeedbackDeliveryEnabled(long accountId, boolean enabled) {
        var account = accounts.findByIdForUpdate(accountId).orElseThrow();
        if (account.getStatus() != Account.Status.ACTIVE)
            throw new IllegalStateException("Only an active account can choose feedback delivery");
        account.setFeedbackDeliveryEnabled(enabled);
        accounts.save(account);
    }

    @Override
    @Transactional
    public void setAiChoice(long accountId, @Nullable AiChoice choice, @Nullable String wording) {
        var account = accounts.findByIdForUpdate(accountId).orElseThrow();
        if (account.getStatus() != Account.Status.ACTIVE)
            throw new IllegalStateException("Only an active account can choose AI use");
        var before = account.getAiChoice();
        // PostgreSQL keeps microseconds: the journal names the moment that the account stores.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var previousAt = account.getAiChoiceAt();
        // A recovery compares the times of the answers, and the clock can step back between two of them.
        if (previousAt != null && !now.isAfter(previousAt)) now = previousAt.plus(1, ChronoUnit.MICROS);
        account.setAiChoice(choice);
        account.setAiChoiceAt(choice == null ? null : now);
        account.setAiChoiceWording(choice == null ? null : wording);
        // This write discloses only the workspace scope, so a personal confirmation no longer covers the choice.
        account.setAiPersonalScopeAt(null);
        accounts.save(account);
        if (choice != null && choice.permitsLessThan(before)) {
            journal.record(PrivacyJournalKind.AI_CHOICE_NARROWED, narrowedAiChoice(accountId, choice, now, wording));
        } else if (choice != null && choice == before) {
            // The same answer again can be a retry of a request whose journal copy was still pending.
            journal.confirmPending(
                    PrivacyJournalKind.AI_CHOICE_NARROWED, Map.of("accountId", accountId, "choice", choice));
        }
        events.publishEvent(new AiChoiceChangedEvent(accountId));
    }

    public static Map<String, Object> narrowedAiChoice(
            long accountId, AiChoice choice, Instant decidedAt, @Nullable String wording) {
        Map<String, Object> refs =
                new HashMap<>(Map.of("accountId", accountId, "choice", choice, "decidedAt", decidedAt));
        if (wording != null) refs.put("wording", wording);
        return refs;
    }

    @Transactional(readOnly = true)
    public @Nullable Choice choice(long accountId) {
        return accounts.findById(accountId)
                .filter(account -> account.getAiChoice() != null)
                .map(account -> new Choice(
                        Objects.requireNonNull(account.getAiChoice()).name(),
                        Objects.requireNonNull(account.getAiChoiceAt()),
                        account.getAiChoiceWording()))
                .orElse(null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean confirmAiPersonalScope(long accountId, AiChoice shown) {
        var account = accounts.findById(accountId).orElseThrow();
        if (account.getAiChoice() != shown) return false;
        if (shown == AiChoice.NO_AI || account.getAiPersonalScopeAt() != null) return true;
        account.setAiPersonalScopeAt(clock.instant());
        accounts.save(account);
        return true;
    }

    /** A withdrawal only narrows what Hephaestus may do, so it holds for an account in any state. */
    @Override
    @Transactional
    public void withdrawAiPersonalScope(long accountId) {
        var account = accounts.findByIdForUpdate(accountId).orElseThrow();
        if (account.getAiPersonalScopeAt() == null) return;
        account.setAiPersonalScopeAt(null);
        accounts.save(account);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ZoneId> timeZone(long accountId) {
        return accounts.findById(accountId)
                .map(Account::getTimeZone)
                .filter(KNOWN_ZONES::contains)
                .map(ZoneId::of);
    }

    @Override
    @Transactional
    public void setTimeZone(long accountId, @Nullable String timeZone) {
        if (timeZone != null && !KNOWN_ZONES.contains(timeZone))
            throw new IllegalArgumentException("Unknown time zone: " + timeZone);
        var account = accounts.findByIdForUpdate(accountId).orElseThrow();
        account.setTimeZone(timeZone);
        accounts.save(account);
    }

    private static AccountView view(Account account) {
        return new AccountView(
                Objects.requireNonNull(account.getId()),
                account.getStatus(),
                account.getDisplayName(),
                account.getAiChoice(),
                account.getAiChoiceAt(),
                account.isFeedbackDeliveryEnabled());
    }

    /** @param wordingVersion the version of the wording that the person saw; {@code null} when it was not recorded */
    public record Choice(
            String aiChoice, Instant updatedAt, @Nullable String wordingVersion) {}
}
