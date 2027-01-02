package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataAdminController.NoOwnExport;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest.State;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * The file that an admin hands over to a person who never signed in and so cannot export it. It is the file of the person's own
 * export, and Hephaestus keeps no copy of it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class PersonDataCopies {
    private final PersonDataService requests;
    private final PersonIdentityResolver resolver;
    private final AccountRepository accounts;
    private final ExportRunner runner;
    private final OwnerScope owners;
    private final ObjectMapper mapper;
    private final Clock clock;

    /** @param identities the exact identities of the preview, for the audit trail */
    record Copy(byte[] file, List<PersonIdentity> identities) {}

    /** The preview shows the admin whose identities these are, so a copy needs one that is still open. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Copy of(UUID id) {
        var request = requests.get(id).request();
        var scopeJson = request.getScopeJson();
        if (scopeJson == null
                || request.getState() != State.PREVIEW
                || !request.getExpiresAt().isAfter(clock.instant()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This preview is no longer available. Create a new preview.");
        var previewed = mapper.readValue(scopeJson, PersonScope.class);
        // The person can have signed in, or got their account back, after the preview.
        Long account =
                resolver.resolve(previewed.accountId(), previewed.identities()).accountId();
        var reason = noOwnExport(account);
        // Otherwise a block would let an admin read what only the person may read.
        if (reason != NoOwnExport.NEVER_SIGNED_IN)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    reason == NoOwnExport.BLOCKED
                            ? "This account is blocked. Unblock it, then ask the person to export their data."
                            : "Only the person can export this data, in their settings. An admin cannot download it.");
        if (account != null) owners.ofJob(account);
        return new Copy(
                mapper.writeValueAsBytes(runner.render(account, previewed.identities())), previewed.identities());
    }

    /**
     * Why the person cannot export their own data, or null if they can. A person whose work a workspace collected can
     * have an account that nobody signed in to.
     */
    @Nullable
    NoOwnExport noOwnExport(@Nullable Long accountId) {
        if (accountId == null) return NoOwnExport.NEVER_SIGNED_IN;
        var account = accounts.findById(accountId).orElse(null);
        if (account == null) return null;
        return switch (account.getStatus()) {
            case UNCLAIMED -> NoOwnExport.NEVER_SIGNED_IN;
            case BLOCKED -> NoOwnExport.BLOCKED;
            case ACTIVE, DELETING, DELETED -> null;
        };
    }
}
