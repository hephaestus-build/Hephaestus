package de.tum.cit.aet.hephaestus.context.commands.declared;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ActionSettingRows extends Repository<ActionSetting, ActionSetting.Key> {
    /** What a workspace chose for one action. */
    record Chosen(String tool, String action, boolean enabled) {}

    /** Reads in the transaction of any caller, also one that is bound to an account. While another workspace is bound, the answer is false. */
    @Query(value = "SELECT public.workspace_action_choice(:workspaceId, :tool, :action)", nativeQuery = true)
    Optional<Boolean> chosen(long workspaceId, String tool, String action);

    @Query("""
            select new de.tum.cit.aet.hephaestus.context.commands.declared.ActionSettingRows$Chosen(s.tool, s.action, s.enabled)
              from ActionSetting s where s.workspaceId = :workspaceId order by s.tool, s.action
            """)
    List<Chosen> chosen(long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO workspace_action_setting (workspace_id, tool, action, enabled, changed_at)
            VALUES (:workspaceId, :tool, :action, :enabled, now())
            ON CONFLICT (workspace_id, tool, action) DO UPDATE SET enabled = EXCLUDED.enabled, changed_at = now()
            """, nativeQuery = true)
    void choose(long workspaceId, String tool, String action, boolean enabled);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM workspace_action_setting
             WHERE workspace_id = :workspaceId AND tool = :tool AND action = :action
            """, nativeQuery = true)
    int reset(long workspaceId, String tool, String action);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM workspace_action_setting WHERE workspace_id = :workspaceId", nativeQuery = true)
    int eraseWorkspace(long workspaceId);
}
