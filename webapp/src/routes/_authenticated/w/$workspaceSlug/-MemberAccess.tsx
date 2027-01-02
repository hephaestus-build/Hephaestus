import { useQuery } from "@tanstack/react-query";
import { getPersonOptions } from "@/api/@tanstack/react-query.gen";
import {
	memberKey,
	type MemberAccessRow,
} from "@/areas/organizations/membership/admin/members/workspace-members";
import { WorkspaceMemberAccess } from "@/areas/organizations/membership/admin/members/WorkspaceMemberAccess";
import { accountName } from "@/domain/people/account-name";
import type { WorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { queryLoadState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useMemberActions } from "./admin/-use-member-actions";

export default function MemberAccess({
	visibilityReads,
	workspaceSlug,
	accountId,
	readerRole,
	hasRoster,
}: {
	visibilityReads: ReadonlySet<string>;
	workspaceSlug: string;
	accountId: string;
	readerRole: WorkspaceRole;
	hasRoster?: boolean;
}) {
	const personKey = memberKey(accountId);
	const options = getPersonOptions({ path: { workspaceSlug, personKey } });
	const query = useQuery({ ...options, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const { member, membership, key } = query.isSuccess ? query.data : {};
	// A member who left is brought back under Members, not here.
	const members: MemberAccessRow[] =
		key === personKey && member !== undefined && membership !== undefined && !membership.leftAt
			? [
					{
						name: accountName(member),
						membership: {
							account: member,
							role: membership.role,
							roleSource: membership.roleSource,
							leftAt: null,
						},
					},
				]
			: [];
	const { controls, dialogs } = useMemberActions({
		visibilityReads,
		workspaceSlug,
		readerRole,
		members,
		hasRoster,
	});
	return (
		<>
			<WorkspaceMemberAccess member={members[0]} state={queryLoadState(query)} {...controls} />
			{dialogs}
		</>
	);
}
