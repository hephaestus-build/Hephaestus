package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics.MembershipStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What an answer of Slack's {@code users.info} says about the membership of a person who writes to Hephaestus. */
class SlackMembershipTest extends BaseUnitTest {

    private static final String TEAM = "T1";
    private static final String PERSON = "U1";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ObjectNode answer = (ObjectNode) mapper.readTree("""
            {"ok":true,"user":{"id":"U1","team_id":"T1","deleted":false,"is_restricted":false,
            "is_ultra_restricted":false,"is_bot":false,"is_app_user":false}}
            """);
    private final ObjectNode user = (ObjectNode) answer.path("user");

    @Test
    void shouldConfirmAFullMemberAlsoWithoutTheDeletedFlag() {
        assertThat(status(answer)).isEqualTo(MembershipStatus.CONFIRMED);

        user.remove("deleted");

        assertThat(status(answer)).isEqualTo(MembershipStatus.CONFIRMED);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "is_restricted",
                "is_ultra_restricted",
                "deleted",
                "is_stranger",
                "is_external",
                "is_bot",
                "is_app_user",
                "is_invited_user",
                "is_profile_only_user",
                "is_forgotten",
                "is_connector_bot",
                "is_workflow_bot"
            })
    void shouldRefuseTheSlackUserWhenAFlagSaysThatTheyAreNoFullMember(String flag) {
        user.put(flag, true);

        assertThat(status(answer)).isEqualTo(MembershipStatus.INELIGIBLE);
    }

    @Test
    void shouldRefuseAUserOfAnotherTeam() {
        user.put("team_id", "T2");

        assertThat(status(answer)).isEqualTo(MembershipStatus.INELIGIBLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"is_restricted", "is_ultra_restricted", "is_bot", "is_app_user", "id", "team_id"})
    void shouldConfirmNobodyWhenSlackLeavesOutARequiredField(String field) {
        user.remove(field);

        assertThat(status(answer)).isEqualTo(MembershipStatus.PAYLOAD);
    }

    @Test
    void shouldConfirmNobodyWhenSlackAnswersForAnotherPerson() {
        user.put("id", "U2");

        assertThat(status(answer)).isEqualTo(MembershipStatus.PAYLOAD);
    }

    @Test
    void shouldConfirmNobodyWhenSlackReturnsANonBooleanDeletionFlag() {
        user.put("deleted", "false");

        assertThat(status(answer)).isEqualTo(MembershipStatus.PAYLOAD);
    }

    @ParameterizedTest
    @CsvSource({
        "missing_scope, PROVIDER",
        "invalid_auth, CREDENTIAL",
        "token_expired, CREDENTIAL",
        "token_revoked, CREDENTIAL",
        "account_inactive, CREDENTIAL",
        "user_not_found, INELIGIBLE"
    })
    void shouldReadTheErrorOfARefusedLookup(String error, MembershipStatus expected) {
        assertThat(status(error(error))).isEqualTo(expected);
    }

    /** The inbox takes a 503 as an outage of the provider, so the attempt does not count. */
    @ParameterizedTest
    @ValueSource(strings = {"internal_error", "fatal_error", "service_unavailable", "request_timeout"})
    void shouldFailAsAnOutageWhenTheBodyReportsOne(String error) {
        assertThatThrownBy(() -> status(error(error)))
                .isInstanceOfSatisfying(
                        RestClientResponseException.class,
                        outage -> assertThat(outage.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private ObjectNode error(String error) {
        return mapper.createObjectNode().put("ok", false).put("error", error);
    }

    private static MembershipStatus status(ObjectNode answer) {
        return SlackMembership.status(answer, TEAM, PERSON);
    }
}
