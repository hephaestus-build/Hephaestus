package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.EnumNamingStrategies;
import tools.jackson.databind.JsonNode;

/** One module's part of the person's file. Only the runner assembles the document. */
public interface DataOwner {
    enum Owner {
        MENTOR,
        REVIEWS,
        PRACTICES,
        WORK,
        DELIVERY,
        AI,
        CONNECTIONS,
        WORKSPACES,
        INSTANCE,
        ACCOUNTS
    }

    Owner owner();

    Set<String> stores();

    List<Section> export(ExportRequest request);

    sealed interface ExportRequest permits Current, Frozen {}

    record Current(long accountId) implements ExportRequest {}

    /** The original scope and the visible keys of this module alone. */
    record Frozen(PersonScope scope, Map<String, PersonDataSelection> selections) implements ExportRequest {
        public Frozen {
            selections = Map.copyOf(selections);
        }
    }

    /** Fields of the portable file in wire order. Access requests use the stable store names instead. */
    enum PortableField {
        ACCOUNT,
        IDENTITIES,
        WORKSPACE_MEMBERSHIPS,
        FEATURE_FLAGS,
        PREFERENCES,
        AUTH_EVENTS,
        AI_CHOICE,
        NOTIFICATION_PREFERENCES,
        PASSKEYS,
        CONVERSATION_MESSAGES,
        TEAM_MESSAGES,
        FEEDBACK_RECEIVED,
        FEEDBACK_RESPONSES,
        PERSONAL_GOAL,
        PERSONAL_GOAL_WORKSPACE,
        SLACK_PERSONAL_CONTEXT,
        CAPTURED_WORK,
        PRIVATE_REVIEW_OBSERVATIONS,
        MENTORING_PLAN_MILESTONES;

        public String key() {
            return EnumNamingStrategies.LOWER_CAMEL_CASE.convertEnumToExternalName(null, null, name());
        }
    }

    /** The name is the existing file key. The value holds only the fields that the owner chose to disclose. */
    record Section(String name, JsonNode value) {
        public Section(PortableField field, JsonNode value) {
            this(field.key(), value);
        }
    }
}
