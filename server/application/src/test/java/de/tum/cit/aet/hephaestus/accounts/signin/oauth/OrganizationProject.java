package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/** Each organization sees the same person and native repository at the same address. */
public record OrganizationProject(long account, long workspace, long server, long repository) {
    public static OrganizationProject create(JdbcTemplate owner, long id) {
        long account = insert(owner, """
                INSERT INTO account(organization_id, display_name, primary_email, primary_email_verified_at)
                VALUES (?, 'Sam', 'sam@example.test', now()) RETURNING id
                """, id);
        long workspace = insert(owner, """
                INSERT INTO workspace(organization_id, display_name, slug, status, created_at)
                VALUES (?, 'Project', 'project', 'ACTIVE', now()) RETURNING id
                """, id);
        long server = insert(owner, """
                INSERT INTO integration_server(organization_id, type, server_url, created_at)
                VALUES (?, 'GITHUB', 'https://github.com', now()) RETURNING id
                """, id);
        // A new repository narrows the connections of the bound organization.
        long repository = insert(owner, """
                WITH bound AS MATERIALIZED (
                    SELECT id, set_config('hephaestus.organization_id', organization_id::text, true)
                      FROM integration_server WHERE id = ?)
                INSERT INTO github.repository(native_id, server_id, name, name_with_owner, html_url, visibility,
                    default_branch, is_archived, is_disabled, is_private)
                SELECT 123, id, 'editor', 'course/editor', 'https://github.com/course/editor', 'PRIVATE',
                    'main', false, false, true FROM bound RETURNING id
                """, server);
        owner.update("""
                INSERT INTO membership(organization_id, workspace_id, account_id, joined_at)
                VALUES (?, ?, ?, now())
                """, id, workspace, account);
        owner.update("""
                INSERT INTO identity(organization_id, account_id, server_id, provider_user_key, linked_via, linked_at)
                VALUES (?, ?, ?, '321', 'SIGN_IN', now())
                """, id, account, server);
        return new OrganizationProject(account, workspace, server, repository);
    }

    private static long insert(JdbcTemplate owner, String statement, long value) {
        return Objects.requireNonNull(owner.queryForObject(statement, Long.class, value));
    }
}
