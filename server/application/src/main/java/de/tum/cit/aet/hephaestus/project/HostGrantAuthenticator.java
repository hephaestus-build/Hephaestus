package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.project.spi.ProjectTeams;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks a host's team grant at each request (ADR 0166 rule 5). An ended grant, an unknown one, or one whose account
 * is not active is {@link Outcome.Invalid} (401). A grant whose account is no longer a current member of the team and
 * the workspace is {@link Outcome.NotMember}, which answers like an unknown team (404).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class HostGrantAuthenticator {

    private final HostGrantRepository grants;
    private final AccountDirectory accounts;
    private final ProjectTeams teams;
    private final Clock clock;

    public sealed interface Outcome {
        record Granted(HostGrantPrincipal principal) implements Outcome {}

        record Invalid() implements Outcome {}

        record NotMember() implements Outcome {}
    }

    @Transactional(readOnly = true)
    public Outcome authenticate(String token) {
        var grant = grants.findByTokenHash(hash(token)).orElse(null);
        if (grant == null
                || grant.getRevokedAt() != null
                || !grant.getExpiresAt().isAfter(clock.instant())) {
            return new Outcome.Invalid();
        }
        if (accounts.find(grant.getAccountId())
                .filter(AccountDirectory.AccountView::active)
                .isEmpty()) {
            return new Outcome.Invalid();
        }
        if (!teams.isCurrentMember(grant.getWorkspaceId(), grant.getTeamId(), grant.getAccountId())) {
            return new Outcome.NotMember();
        }
        return new Outcome.Granted(new HostGrantPrincipal(
                grant.getId(), grant.getWorkspaceId(), grant.getTeamId(), grant.getAccountId(), grant.getHostKind()));
    }

    @Transactional(readOnly = true)
    public List<HostGrantRepository.OpenGrant> listOpen(long accountId) {
        return grants.listOpen(accountId, clock.instant());
    }

    /** Ends an open grant owned by this account (rule 6). Its next request is {@link Outcome.Invalid}. */
    @Transactional
    public boolean end(long accountId, UUID grantId) {
        return grants.revoke(accountId, grantId, clock.instant()) == 1;
    }

    /** Every 401 of the host API, one body, so it does not tell a missing, unknown, ended or inactive grant apart. */
    public static ProblemDetail invalidGrant() {
        var problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Connect this editor to Hephaestus again.");
        problem.setProperty("reason", "GRANT_INVALID");
        return problem;
    }

    /** A grant whose account is no longer a member answers like a team that does not exist (rule 5). */
    public static ProblemDetail unknownTeam() {
        return new TeamSubmissionRefusedException(TeamSubmissionRefusedException.Reason.UNAVAILABLE).getBody();
    }

    /** A host request that carries the account session cookie (rule 7): refused before any credential is read. */
    public static ProblemDetail sessionRefused() {
        var problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "An editor host sends its team grant only, without a Hephaestus session.");
        problem.setProperty("reason", "SESSION_REFUSED");
        return problem;
    }

    /** The stored form of a grant or a user code: the lowercase hex SHA-256 of its UTF-8 bytes. Only hashes are kept. */
    public static String hash(String secret) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime provides SHA-256", e);
        }
    }
}
