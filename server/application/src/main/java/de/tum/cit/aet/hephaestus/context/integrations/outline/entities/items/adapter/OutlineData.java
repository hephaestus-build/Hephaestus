package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter;

import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.child;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.connection;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.internal;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.item;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable.shared;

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
public class OutlineData implements IntegrationTables {
    private final IntegrationRows rows;

    @Override
    public List<IntegrationTable> tables() {
        return List.of(
                connection(
                        "outline.collection",
                        internal(
                                "version",
                                "collection_id",
                                "name",
                                "url_id",
                                "color",
                                "icon",
                                "description",
                                "permission",
                                "proof_generation",
                                "reader_lifecycle",
                                "reader_credential",
                                "last_sync_error",
                                "documents_upstream",
                                "exports_skipped_for_budget")),
                connection("outline.group", internal("group_id", "name")),
                child("outline.collection_group_membership", internal("collection_id", "group_id", "permission")),
                rows.linked(
                        "outline.document_user", "workspace_id", "connection_id", "document_id", "revision", "guest"),
                rows.linked("outline.group_membership", "workspace_id", "connection_id", "group_id"),
                rows.linked(
                        "outline.collection_membership",
                        "workspace_id",
                        "connection_id",
                        "collection_id",
                        "permission"),
                child(
                        "outline.comment",
                        internal("reader_registration", "reader_generation", "document_revision"),
                        shared("comment_id", "document_id", "parent_comment_id"),
                        rows.role("outline_comment_resolver", "resolver_subject")
                                .disclose("The resolver needs the comment and time.", "comment_id", "resolved_at"),
                        rows.author("outline_comment", "author_subject", "body", "anchor_text")),
                child(
                        "outline.revision",
                        internal("reader_registration", "reader_generation", "document_revision"),
                        shared("document_id", "revision_id"),
                        rows.author("outline_revision", "author_subject")),
                item(
                        "outline.document",
                        internal(
                                "reader_registration",
                                "reader_generation",
                                "content_hash",
                                "version",
                                "comments_revision",
                                "revisions_revision",
                                "activity_tried_at"),
                        shared(
                                "document_id",
                                "collection_id",
                                "collection_slug",
                                "parent_document_id",
                                "title",
                                "slug",
                                "body_markdown",
                                "outline_revision"),
                        rows.author("outline_document", "created_by_subject", "created_by_name"),
                        rows.role("outline_document_editor", "updated_by_subject", "updated_by_name")
                                .disclose(
                                        "The editor needs the document and time.",
                                        "document_id",
                                        "outline_updated_at")),
                child(
                                "outline.document_collaborator",
                                rows.participant("outline_document_collaborator", "collaborator_subject")
                                        .disclose("The collaborator needs the document.", "document_id"))
                        .ownedBy(
                                List.of("connection_id", "document_id", "workspace_id", "collaborator_subject"),
                                List.of("workspace_id", "connection_id")));
    }
}
