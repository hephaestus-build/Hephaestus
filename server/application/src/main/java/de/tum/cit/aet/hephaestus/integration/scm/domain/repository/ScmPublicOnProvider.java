package de.tum.cit.aet.hephaestus.integration.scm.domain.repository;

import de.tum.cit.aet.hephaestus.integration.core.framework.MonitoredRepositoryScope;
import de.tum.cit.aet.hephaestus.integration.core.framework.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.integration.core.spi.PublicOnProvider;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A repository item's answer, by the conditions that the public activity pages read: the repository's stored visibility,
 * and a monitor of the workspace that covers it and confirmed it public within the maximum age.
 */
@Component
@RequiredArgsConstructor
class ScmPublicOnProvider implements PublicOnProvider {
    private final NamedParameterJdbcTemplate jdbc;
    private final PublicRepositoryVisibility visibility;

    @Override
    @Transactional(readOnly = true)
    public Answer publicOnProvider(long workspaceId, long itemId) {
        var answers = jdbc.query(
                """
                SELECT (%s) AS stored_public, EXISTS (
                    SELECT 1 FROM repository_to_monitor m
                    WHERE m.workspace_id = :workspace AND m.name_with_owner = r.name_with_owner
                      AND EXISTS (SELECT 1 FROM repository_to_monitor rtm WHERE rtm.id = m.id AND %s)
                      AND %s) AS confirmed
                FROM item i JOIN repository r ON r.id = i.source_id
                WHERE i.workspace_id = :workspace AND i.id = :item AND i.kind = 'scm.repository'
                """.formatted(
                                PublicRepositoryVisibility.REPOSITORY,
                                MonitoredRepositoryScope.NATIVE_RTM_R,
                                PublicRepositoryVisibility.MONITOR),
                Map.of("workspace", workspaceId, "item", itemId, "visibilityMaxAgeSeconds", visibility.maxAgeSeconds()),
                (rs, row) -> !rs.getBoolean("stored_public")
                        ? Answer.NOT_PUBLIC
                        : rs.getBoolean("confirmed") ? Answer.PUBLIC : Answer.UNCONFIRMED);
        return answers.isEmpty() ? Answer.NOT_PUBLIC : answers.getFirst();
    }
}
