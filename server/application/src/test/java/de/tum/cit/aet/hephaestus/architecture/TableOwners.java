package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AssociationOverrides;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinTable;
import jakarta.persistence.Table;
import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import org.springframework.modulith.core.ApplicationModules;

/** Supplies the table ownership rules with their shared map. */
final class TableOwners {

    private TableOwners() {}

    /** The package of the owner of each table that no entity or association maps, below the base package. */
    static final Map<String, String> NATIVE_TABLES = Map.ofEntries(
            Map.entry("event_publication", "platform"),
            Map.entry("shedlock", "platform"),
            Map.entry("artifact_trace", "context"),
            Map.entry("repository_connection", "context"),
            Map.entry("first_admin", "accounts"),
            Map.entry("organization_erasure", "accounts"),
            Map.entry("auth_rate_limit_bucket", "accounts"),
            Map.entry("account_public_activity_hidden_by_default", "accounts"),
            Map.entry("restore_barrier", "context.commands.action"),
            Map.entry("learning_catalog_entry", "learning"),
            Map.entry("learning_entry", "learning"),
            Map.entry("learning_entry_picture", "learning"),
            Map.entry("learning_entry_version", "learning"),
            Map.entry("learning_link", "learning"),
            Map.entry("learning_settings", "learning"),
            Map.entry("review_person", "reviews"),
            Map.entry("reviews.answer_option", "reviews"),
            Map.entry("reviews.check_finding", "reviews"),
            Map.entry("reviews.check_person", "reviews"),
            Map.entry("reviews.criterion", "reviews"),
            Map.entry("reviews.criterion_basis", "reviews"),
            Map.entry("reviews.criterion_learning", "reviews"),
            Map.entry("reviews.criterion_version", "reviews"),
            Map.entry("reviews.dispute", "reviews"),
            Map.entry("reviews.evaluator_output", "reviews"),
            Map.entry("reviews.evidence", "reviews"),
            Map.entry("reviews.evidence_person", "reviews"),
            Map.entry("reviews.finding", "reviews"),
            Map.entry("reviews.finding_basis", "reviews"),
            Map.entry("reviews.finding_learning", "reviews"),
            Map.entry("reviews.finding_version", "reviews"),
            Map.entry("reviews.review_check", "reviews"),
            Map.entry("reviews.review_coverage", "reviews"),
            Map.entry("reviews.review_not_checked", "reviews"),
            Map.entry("reviews.review_workflow", "reviews"),
            Map.entry("reviews.workflow_event_off", "reviews"),
            Map.entry("reviews.workflow_version_criterion", "reviews"),
            Map.entry("item_event_change", "context"),
            Map.entry("review_organization", "reviews"),
            Map.entry("mentoring_organization", "mentoring"),
            Map.entry("mentoring_settings", "mentoring"),
            Map.entry("mentoring_connection", "mentoring"),
            Map.entry("git.repository", "context"),
            Map.entry("git.actor", "context"),
            Map.entry("git.commit_actor", "context"),
            Map.entry("git.commit_parent", "context"),
            Map.entry("github.commit", "context"),
            Map.entry("github.pull_request_commit", "context"),
            Map.entry("github.workspace_team", "context"),
            Map.entry("outline.collection_group_membership", "context"),
            Map.entry("outline.collection_membership", "context"),
            Map.entry("outline.comment", "context"),
            Map.entry("outline.document_collaborator", "context"),
            Map.entry("outline.document_user", "context"),
            Map.entry("outline.group", "context"),
            Map.entry("outline.group_membership", "context"),
            Map.entry("outline.revision", "context"),
            // The Slack tables of channels and messages belong to Work, whose package this still is.
            Map.entry("slack.channel_member", "mentoring.integrations.slack.domain"),
            Map.entry("slack.team_member", "mentoring.integrations.slack.domain"),
            Map.entry("slack.direct_message_grant", "mentoring"),
            Map.entry("personal_message_delivery", "mentoring"),
            Map.entry("personal_message_place", "mentoring"),
            Map.entry("recurring_feedback", "mentoring"),
            Map.entry("recurring_feedback_basis", "mentoring"));

    /** Each mapped table and its owner: the class that maps it, or the package of {@link #NATIVE_TABLES}. */
    static Map<String, String> byTable(ApplicationModules modules) {
        Map<String, String> owners = new TreeMap<>(NATIVE_TABLES);
        for (var module : modules) {
            for (JavaClass type : module.getBasePackage().stream().toList()) {
                String name = type.getName().substring(BASE_PACKAGE.length() + 1);
                if (type.isAnnotatedWith(Entity.class)) owners.put(table(type), name);
                for (JoinTable table : overriddenTables(type)) owners.put(named(table.schema(), table.name()), name);
                for (JavaField field : type.getFields())
                    associationTable(field, JoinTable.class, table -> named(table.schema(), table.name()))
                            .ifPresent(table -> owners.put(table, name));
                for (JavaField field : type.getFields())
                    associationTable(field, CollectionTable.class, table -> named(table.schema(), table.name()))
                            .ifPresent(table -> owners.put(table, name));
                for (JavaMethod method : type.getMethods()) {
                    if (!method.isAnnotatedWith(JoinTable.class)) continue;
                    var table = method.getAnnotationOfType(JoinTable.class);
                    owners.put(named(table.schema(), table.name()), name);
                }
            }
        }
        owners.remove("");
        return owners;
    }

    /** The join tables that an entity gives to the associations of its mapped superclass. */
    private static List<JoinTable> overriddenTables(JavaClass entity) {
        var overrides = entity.isAnnotatedWith(AssociationOverrides.class)
                ? List.of(entity.getAnnotationOfType(AssociationOverrides.class).value())
                : entity.isAnnotatedWith(AssociationOverride.class)
                        ? List.of(entity.getAnnotationOfType(AssociationOverride.class))
                        : List.<AssociationOverride>of();
        return overrides.stream().map(AssociationOverride::joinTable).toList();
    }

    private static <A extends Annotation> Optional<String> associationTable(
            JavaField field, Class<A> annotation, Function<A, String> name) {
        return field.isAnnotatedWith(annotation)
                ? Optional.of(name.apply(field.getAnnotationOfType(annotation)))
                : Optional.empty();
    }

    static String table(JavaClass entity) {
        var table = entity.isAnnotatedWith(Table.class) ? entity.getAnnotationOfType(Table.class) : null;
        if (table != null && !table.name().isBlank()) return named(table.schema(), table.name());
        return entity.getSimpleName().replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    /**
     * The name of a table with its schema, unless that is {@code public}. A reserved word such as "user" is quoted in the
     * mapping, and the database names it without quotes.
     */
    private static String named(String schema, String table) {
        String name = schema.isBlank() || schema.equals("public") || table.isBlank() ? table : schema + "." + table;
        return name.replace("\"", "").toLowerCase(Locale.ROOT);
    }
}
