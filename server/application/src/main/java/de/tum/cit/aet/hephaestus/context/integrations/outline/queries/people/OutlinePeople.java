package de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineAccessSourceDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineCollectionAccessDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineCollectionMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineGroupDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineGroupMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people.OutlinePeopleAnswers.OutlineMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.MemberQuery;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.View;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The groups of Outline and who can open a collection, as the caller sees them. The caller sees a collection that they
 * can open in Outline, and a group that such a collection names. Only people who linked their Outline account are known.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class OutlinePeople {
    private static final String COLLECTION = "COLLECTION";
    private static final String GROUP = "GROUP";

    private final ToolGroups groups;

    public List<OutlineGroupDTO> groups(long workspaceId) {
        return view(workspaceId).of(GROUP).stream()
                .map(place -> new OutlineGroupDTO(id(place), ToolGroups.name(place), ToolGroups.server(place)))
                .toList();
    }

    public CursorPageDTO<OutlineCollectionMemberDTO> collectionMembers(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId);
        return groups.members(
                view,
                view.one("Collection", id, view.of(COLLECTION), OutlinePeople::id),
                query,
                (person, memberships) -> new OutlineCollectionMemberDTO(
                        person,
                        memberships.stream()
                                .map(membership -> new OutlineAccessSourceDTO(
                                        membership.person().key(),
                                        group(view, membership),
                                        groups.role(view, membership)))
                                .toList()));
    }

    public CursorPageDTO<OutlineGroupMemberDTO> groupMembers(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId);
        return groups.members(
                view,
                view.one("Group", id, view.of(GROUP), OutlinePeople::id),
                query,
                (person, memberships) -> new OutlineGroupMemberDTO(
                        person,
                        memberships.stream()
                                .map(membership -> membership.person().key())
                                .distinct()
                                .toList()));
    }

    public List<OutlineMembershipsDTO> memberships(long workspaceId, List<String> people) {
        var view = view(workspaceId);
        return groups.memberships(view, people).stream()
                .map(account -> new OutlineMembershipsDTO(
                        account.personKey(),
                        account.accountKey(),
                        of(view, account.memberships(), COLLECTION).stream()
                                .map(membership -> new OutlineCollectionAccessDTO(
                                        ToolGroups.storedId(membership.placeKey()),
                                        group(view, membership),
                                        groups.role(view, membership)))
                                .toList(),
                        of(view, account.memberships(), GROUP).stream()
                                .map(membership -> ToolGroups.storedId(membership.placeKey()))
                                .distinct()
                                .toList()))
                .toList();
    }

    private static List<Member> of(View view, List<Member> memberships, String kind) {
        return memberships.stream()
                .filter(membership -> {
                    var place = view.find(membership.placeKey());
                    return place != null && kind.equals(place.kind());
                })
                .toList();
    }

    /** The group that gives a permission, only if the caller sees that group. */
    private static @Nullable String group(View view, Member membership) {
        var group = view.find(membership.grantedBy());
        return group == null ? null : id(group);
    }

    private View view(long workspaceId) {
        return groups.view(workspaceId, IntegrationKind.OUTLINE);
    }

    private static String id(Place place) {
        return ToolGroups.storedId(place.key());
    }
}
