package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.List;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

@WorkspaceAgnostic("A provider names what it deleted, and each workspace that has an item for it loses that item")
public interface ScmItemSourceQuery extends Repository<Item, Long> {
    @NativeQuery("SELECT workspace_id, id AS item_id FROM item WHERE kind = :kind AND source_id = :sourceId")
    List<WorkspaceItem> deletedItems(String kind, long sourceId);

    record WorkspaceItem(long workspaceId, long itemId) {}
}
