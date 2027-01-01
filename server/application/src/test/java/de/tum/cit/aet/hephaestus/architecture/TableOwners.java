package de.tum.cit.aet.hephaestus.architecture;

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

    /** The owner module of each table that no entity or association maps. */
    static final Map<String, String> NATIVE_TABLES = Map.ofEntries(
            Map.entry("event_publication", "platform"),
            Map.entry("shedlock", "platform"),
            Map.entry("artifact_trace", "work"),
            Map.entry("first_admin", "accounts"),
            Map.entry("organization_erasure", "accounts"),
            Map.entry("auth_rate_limit_bucket", "accounts"),
            Map.entry("account_public_activity_hidden_by_default", "accounts"),
            Map.entry("restore_barrier", "actions"),
            Map.entry("review_history", "reviews"),
            Map.entry("review_person", "reviews"),
            Map.entry("git_repository", "work"),
            Map.entry("github.pull_request_commit", "work"),
            Map.entry("github.workspace_team", "work"),
            Map.entry("outline.collection_group_membership", "work"),
            Map.entry("outline.collection_membership", "work"),
            Map.entry("outline.comment", "work"),
            Map.entry("outline.document_collaborator", "work"),
            Map.entry("outline.document_user", "work"),
            Map.entry("outline.group", "work"),
            Map.entry("outline.group_membership", "work"),
            Map.entry("outline.revision", "work"),
            // The Slack tables of channels and messages belong to Work, whose package this still is.
            Map.entry("slack.channel_member", "mentoring.integrations.slack.domain"),
            Map.entry("slack.team_member", "mentoring.integrations.slack.domain"),
            Map.entry("slack.direct_message_grant", "mentoring"),
            Map.entry("personal_message_delivery", "mentoring"),
            Map.entry("personal_message_place", "mentoring"));

    /** Each mapped table and its owner module. */
    static Map<String, String> byTable(ApplicationModules modules) {
        Map<String, String> owners = new TreeMap<>(NATIVE_TABLES);
        for (var module : modules) {
            String name = module.getIdentifier().toString();
            for (JavaClass type : module.getBasePackage().stream().toList()) {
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
