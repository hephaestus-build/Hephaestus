package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMetrics.MembershipStatus;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.BooleanNode;

public final class SlackMembership {

    private static final List<String> REQUIRED_NON_MEMBER_FLAGS =
            List.of("is_restricted", "is_ultra_restricted", "is_bot", "is_app_user");
    // Slack may omit the deleted field for an active user.
    private static final List<String> OPTIONAL_NON_MEMBER_FLAGS = List.of(
            "deleted",
            "is_stranger",
            "is_external",
            "is_invited_user",
            "is_profile_only_user",
            "is_forgotten",
            "is_connector_bot",
            "is_workflow_bot");

    // The errors that SlackTokenAnswer reads as REFUSED or ENDED. Its package is not published to this module.
    private static final Set<String> REFUSED_TOKEN =
            Set.of("invalid_auth", "token_expired", "token_revoked", "account_inactive");

    private SlackMembership() {}

    public static RestClientResponseException httpFailure(HttpStatusCode status) {
        // The inbox uses the status to classify the failure. Keep provider response data out of the exception.
        return new RestClientResponseException("Slack membership lookup failed", status, "", null, null, null);
    }

    /** A person of this team who is no full member only because Slack limits them to some channels. */
    public static boolean guest(JsonNode response, String teamId) {
        var user = response.path("user");
        return teamId.equals(user.path("team_id").asString(""))
                && (BooleanNode.TRUE.equals(user.path("is_restricted"))
                        || BooleanNode.TRUE.equals(user.path("is_ultra_restricted")))
                && REQUIRED_NON_MEMBER_FLAGS.stream()
                        .allMatch(flag -> user.path(flag).isBoolean())
                && BooleanNode.FALSE.equals(user.path("is_bot"))
                && BooleanNode.FALSE.equals(user.path("is_app_user"))
                && OPTIONAL_NON_MEMBER_FLAGS.stream()
                        .allMatch(flag -> !user.has(flag) || BooleanNode.FALSE.equals(user.path(flag)));
    }

    public static MembershipStatus status(JsonNode response, String teamId, String subject) {
        if (BooleanNode.FALSE.equals(response.path("ok"))) {
            String error = response.path("error").asString("");
            if (SlackSendException.isProviderUnavailable(error)) {
                throw httpFailure(HttpStatus.SERVICE_UNAVAILABLE);
            }
            if (REFUSED_TOKEN.contains(error)) return MembershipStatus.CREDENTIAL;
            return "user_not_found".equals(error) ? MembershipStatus.INELIGIBLE : MembershipStatus.PROVIDER;
        }
        var user = response.path("user");
        var userTeam = user.path("team_id").asString("");
        if (!BooleanNode.TRUE.equals(response.path("ok"))
                || !subject.equals(user.path("id").asString(""))
                || userTeam.isBlank()) return MembershipStatus.PAYLOAD;
        if (!teamId.equals(userTeam)
                || REQUIRED_NON_MEMBER_FLAGS.stream().anyMatch(flag -> BooleanNode.TRUE.equals(user.path(flag)))
                || OPTIONAL_NON_MEMBER_FLAGS.stream().anyMatch(flag -> BooleanNode.TRUE.equals(user.path(flag)))) {
            return MembershipStatus.INELIGIBLE;
        }
        boolean incomplete = REQUIRED_NON_MEMBER_FLAGS.stream()
                        .anyMatch(flag -> !user.path(flag).isBoolean())
                || OPTIONAL_NON_MEMBER_FLAGS.stream()
                        .anyMatch(flag -> user.has(flag) && !user.path(flag).isBoolean());
        return incomplete ? MembershipStatus.PAYLOAD : MembershipStatus.CONFIRMED;
    }
}
