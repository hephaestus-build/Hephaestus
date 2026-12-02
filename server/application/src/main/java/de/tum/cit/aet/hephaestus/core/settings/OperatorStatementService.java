package de.tum.cit.aet.hephaestus.core.settings;

import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.core.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Changes who runs this server (ADR 0125 decision 10). The change and its audit event commit together, or neither
 * does.
 */
@Service
@WorkspaceAgnostic("Singleton instance-wide settings row: no tenant dimension exists")
class OperatorStatementService {
    private final InstanceSettingsRepository settings;
    private final AccountRepository accounts;
    private final Optional<AuthEventLogger> audit;

    OperatorStatementService(
            InstanceSettingsRepository settings, AccountRepository accounts, Optional<AuthEventLogger> audit) {
        this.settings = settings;
        this.accounts = accounts;
        this.audit = audit;
    }

    /** The statement as the admin asked for it; a blank text means "not set". */
    record Change(
            @Nullable String name,
            @Nullable String statementUrl,
            boolean notEmployer,
            @Nullable String supportResources) {}

    /** The settings row, or the fail-safe values that a first write starts from. Inserts no row. */
    @Transactional(readOnly = true)
    public InstanceSettings current() {
        return settings.findById(InstanceSettings.SINGLETON_ID).orElseGet(InstanceSettings::failSafeDefault);
    }

    @Transactional
    public InstanceSettings update(Change requested, @Nullable EntityTagPrecondition precondition) {
        String name = blankToNull(requested.name());
        String statementUrl = blankToNull(requested.statementUrl());
        String supportResources = blankToNull(requested.supportResources());
        if (statementUrl != null && !isWebAddress(statementUrl)) {
            throw new InvalidInputException(
                    "Enter the statement URL as an http or https address with a host and no user name.");
        }
        if (requested.notEmployer() && name == null) {
            throw new InvalidInputException(
                    "Enter who runs this server before you declare that it is not the employer.");
        }

        lockActingAdmin();
        // A first write starts from the fail-safe row, with silent mode engaged.
        settings.insertFailSafeSingletonIfMissing();
        InstanceSettings row = settings.lockById(InstanceSettings.SINGLETON_ID).orElseThrow();
        EntityTagPrecondition.requireExact(precondition, Long.toString(row.getVersion()));

        boolean previousNotEmployer = row.isOperatorNotEmployer();
        if (Objects.equals(row.getOperatorName(), name)
                && Objects.equals(row.getOperatorStatementUrl(), statementUrl)
                && previousNotEmployer == requested.notEmployer()
                && Objects.equals(row.getSupportResources(), supportResources)) {
            return row;
        }
        row.setOperatorName(name);
        row.setOperatorStatementUrl(statementUrl);
        row.setOperatorNotEmployer(requested.notEmployer());
        row.setSupportResources(supportResources);
        // The row lock holds off a silent-mode change, so the full-row update writes the brake as it stands. The
        // version bump makes the stale full-row save of an older replica fail instead of restoring an old statement.
        InstanceSettings saved = settings.saveAndFlush(row);
        record(previousNotEmployer, requested.notEmployer());
        return saved;
    }

    private static @Nullable String blankToNull(@Nullable String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static boolean isWebAddress(String text) {
        try {
            URI uri = new URI(text);
            String scheme = uri.getScheme();
            return uri.isAbsolute()
                    && scheme != null
                    && (scheme.toLowerCase(Locale.ROOT).equals("https")
                            || scheme.toLowerCase(Locale.ROOT).equals("http"))
                    && uri.getHost() != null
                    && uri.getRawUserInfo() == null;
        } catch (URISyntaxException malformed) {
            return false;
        }
    }

    /**
     * Share-locks the acting admin's account before the settings row, the order in which an erasure takes them, and
     * refuses the change unless the account is still active.
     */
    private void lockActingAdmin() {
        boolean active = accounts.lockStatusForShare(CurrentAccount.requireId())
                .filter(Account.Status.ACTIVE.name()::equals)
                .isPresent();
        if (!active) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
    }

    /** Stages the audit event in this transaction; a change that cannot be audited does not commit. */
    private void record(boolean previousNotEmployer, boolean notEmployer) {
        audit.ifPresent(logger -> {
            boolean staged = logger.event(AuthEvent.EventType.OPERATOR_STATEMENT_CHANGED, AuthEvent.Result.SUCCESS)
                    .actingAccount(CurrentAccount.requireId())
                    .details(JsonMapper.shared()
                            .createObjectNode()
                            .put("previousNotEmployer", previousNotEmployer)
                            .put("notEmployer", notEmployer)
                            .toString())
                    .recordInCurrentTransaction();
            if (!staged) {
                throw new IllegalStateException(
                        "The audit event of an operator statement change could not be recorded");
            }
        });
    }
}
