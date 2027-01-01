package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The names the instance knows around a reporter: their own, their colleagues' in each of their workspaces, and the
 * workspaces' names and slugs. Redaction removes them, and a person's name keeps a report off the public route.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class KnownIdentities {
    /** Accounts per summary read, so that one {@code IN} list stays far below PostgreSQL's 65,535 bind parameters. */
    private static final int ACCOUNTS_PER_READ = 1000;

    private final AccountSummaryQuery accounts;
    private final AccountMembershipQuery memberships;
    private final MembershipPageQuery members;

    Redaction.Identities of(long accountId) {
        Set<Long> people = new HashSet<>();
        people.add(accountId);
        Set<String> workspaces = new LinkedHashSet<>();
        for (var membership : memberships.membershipsForAccount(accountId)) {
            workspaces.add(membership.workspaceName());
            workspaces.add(membership.workspaceSlug());
            people.addAll(members.accountIdsToRedact(membership.workspaceId()));
        }
        List<Long> ids = List.copyOf(people);
        Set<String> names = new LinkedHashSet<>();
        for (int from = 0; from < ids.size(); from += ACCOUNTS_PER_READ) {
            var chunk = ids.subList(from, Math.min(from + ACCOUNTS_PER_READ, ids.size()));
            for (var summary : accounts.findAllToRedact(chunk).values()) {
                names.add(summary.displayName());
                String email = summary.email();
                if (email != null && email.indexOf('@') > 0) names.add(email.substring(0, email.indexOf('@')));
            }
        }
        return new Redaction.Identities(names, workspaces);
    }
}
