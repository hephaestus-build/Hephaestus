package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaMethod;
import de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

/** Each native query that takes a run lease belongs in the PostgreSQL eligibility test. */
class AgentRunStartWindowArchTest extends HephaestusArchitectureTest {

    private static final Pattern LEASE_WRITE =
            Pattern.compile("(?is)\\bUPDATE\\s+(?:public\\.)?agent_run\\s+(?:\\w+\\s+)?SET\\s+"
                    + "(?:(?:(?!\\b(?:WHERE|RETURNING)\\b)[^;])*?,\\s*)?"
                    + "(?:state\\s*=\\s*'LEASED'|lease_epoch\\s*=)"
                    + "|\\bINSERT\\s+INTO\\s+(?:public\\.)?agent_run\\b[^;]*'LEASED'");

    @Test
    void shouldCoverEveryNewRunLeaseAndCheckItsStartLimitsAtTheWrite() {
        var writers = classes.stream()
                .flatMap(owner -> owner.getMethods().stream())
                .filter(method -> method.isAnnotatedWith(Query.class))
                .filter(method -> LEASE_WRITE
                        .matcher(method.getAnnotationOfType(Query.class).value())
                        .find())
                .toList();

        String repository = AgentRunRepository.class.getName();
        assertThat(writers)
                .as("enroll every lease writer in AgentRunStartWindowIntegrationTest")
                .extracting(method -> method.getOwner().getName() + "." + method.getName())
                .containsExactlyInAnyOrder(
                        repository + ".claim", repository + ".claimSubject", repository + ".claimServer");
        for (JavaMethod writer : writers) {
            String sql = writer.getAnnotationOfType(Query.class).value();
            // A server run has no digest window and no conversation clock, so it needs no turn stimuli.
            String limits = writer.getName().equals("claimServer")
                    ? AgentRunRepository.SERVER_WITHIN_START_LIMITS
                    : AgentRunRepository.WITHIN_START_LIMITS;
            assertThat(checksAtWrite(sql, limits)).as(writer.getFullName()).isTrue();
        }
    }

    @Test
    void shouldRejectAClaimThatChecksStartLimitsOnlyWhenItPicksACandidate() {
        assertRejectsTheLimitsOnlyAtThePick(
                AgentRunRepository.CLAIMABLE + AgentRunRepository.CLAIM_ORDER + AgentRunRepository.LEASE,
                AgentRunRepository.WITHIN_START_LIMITS);
    }

    @Test
    void shouldRejectAServerClaimThatChecksStartLimitsOnlyWhenItPicksTheRun() {
        assertRejectsTheLimitsOnlyAtThePick(
                "WITH picked AS (SELECT r.id FROM agent_run r WHERE r.id = :runId\n"
                        + AgentRunRepository.SERVER_WITHIN_START_LIMITS + AgentRunRepository.PICK_ONE + ")"
                        + AgentRunRepository.SERVER_LEASE,
                AgentRunRepository.SERVER_WITHIN_START_LIMITS);
    }

    private static void assertRejectsTheLimitsOnlyAtThePick(String claim, String limits) {
        assertThat(checksAtWrite(claim, limits)).isTrue();

        int atWrite = claim.lastIndexOf(limits);
        String mutation = claim.substring(0, atWrite) + claim.substring(atWrite + limits.length());

        assertThat(mutation).contains(limits);
        assertThat(checksAtWrite(mutation, limits)).isFalse();
    }

    private static boolean checksAtWrite(String sql, String limits) {
        var write = LEASE_WRITE.matcher(sql);
        return write.find() && sql.substring(write.start()).contains(limits);
    }
}
