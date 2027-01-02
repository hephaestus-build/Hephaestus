package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.child;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.internal;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubPlanningTables implements IntegrationTables {
    private static final List<String> KEY = List.of("workspace_id", "connection_id", "id");
    private static final List<String> OWNER = List.of("workspace_id", "connection_id");
    private final IntegrationRows rows;

    @Override
    public List<IntegrationTable> tables() {
        return List.of(
                child(
                                "github.discussion",
                                rows.author("github.discussion", "author_subject", "title", "body"),
                                rows.role("github.answer_choice", "chosen_by_subject", "answer_chosen_at")
                                        .disclose("The choice names its discussion and its answer.", "id", "answer_id"),
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "id",
                                        "item_id",
                                        "number",
                                        "category_id",
                                        "category",
                                        "answerable",
                                        "answer_id",
                                        "closed",
                                        "created_at",
                                        "updated_at",
                                        "observed_at",
                                        "url"))
                        .ownedBy(KEY, OWNER),
                child("github.discussion_label", internal("workspace_id", "connection_id", "discussion_id", "label_id"))
                        .ownedBy(List.of("workspace_id", "connection_id", "discussion_id", "label_id"), OWNER),
                child(
                                "github.discussion_comment",
                                rows.author("github.discussion_comment", "author_subject", "body"),
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "id",
                                        "item_id",
                                        "parent_id",
                                        "deleted_at",
                                        "created_at",
                                        "updated_at",
                                        "url"))
                        .ownedBy(KEY, OWNER),
                child(
                                "github.project",
                                rows.author("github.project", "creator_subject", "title", "description", "readme"),
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "id",
                                        "item_id",
                                        "owner_id",
                                        "number",
                                        "closed",
                                        "created_at",
                                        "updated_at",
                                        "observed_at",
                                        "url"))
                        .ownedBy(KEY, OWNER),
                child(
                                "github.project_item",
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "id",
                                        "item_id",
                                        "member_item_id",
                                        "archived",
                                        "updated_at"))
                        .ownedBy(KEY, OWNER),
                child(
                                "github.project_field",
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "id",
                                        "item_id",
                                        "name",
                                        "data_type",
                                        "issue_field_id"))
                        .ownedBy(KEY, OWNER),
                child(
                                "github.project_field_option",
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "field_id",
                                        "id",
                                        "name",
                                        "start_date",
                                        "duration"))
                        .ownedBy(List.of("workspace_id", "connection_id", "field_id", "id"), OWNER),
                child(
                                "github.project_field_value",
                                rows.author(
                                                "github.project_field_value",
                                                "creator_subject",
                                                "text_value",
                                                "number_value",
                                                "date_value",
                                                "options")
                                        .disclose(
                                                "The value needs its field and its place in the Project.",
                                                "field_id",
                                                "membership_id"),
                                internal(
                                        "workspace_id",
                                        "connection_id",
                                        "id",
                                        "membership_id",
                                        "field_id",
                                        "updated_at"))
                        .ownedBy(KEY, OWNER),
                child(
                                "github.project_status_update",
                                rows.author(
                                        "github.project_status_update",
                                        "creator_subject",
                                        "body",
                                        "status",
                                        "start_date",
                                        "target_date"),
                                internal("workspace_id", "connection_id", "id", "item_id", "created_at", "updated_at"))
                        .ownedBy(KEY, OWNER));
    }
}
