import { useQuery } from "@tanstack/react-query";
import { getWorkspaceMembershipOptions } from "@/api/@tanstack/react-query.gen";
import { workspaceMemberRows } from "@/areas/workspaces/admin/members/workspace-members";
import { WorkspaceMemberAccess } from "@/areas/workspaces/admin/members/WorkspaceMemberAccess";
import { queryLoadState } from "@/lib/panel-state";
import type { WorkspaceRole } from "@/lib/workspace-roles";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useMemberActions } from "./admin/-use-member-actions";

export default function MemberAccess({
	workspaceSlug,
	accountId,
	readerRole,
	hasRoster,
}: {
	workspaceSlug: string;
	accountId: string;
	readerRole: WorkspaceRole;
	hasRoster?: boolean;
}) {
	const options = getWorkspaceMembershipOptions({ path: { workspaceSlug, accountId } });
	const query = useQuery({ ...options, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const members = workspaceMemberRows(
		query.isSuccess && query.data.account.id === accountId && query.data.leftAt === null
			? [query.data]
			: [],
	);
	const { controls, dialogs } = useMemberActions({ workspaceSlug, readerRole, members, hasRoster });
	return (
		<>
			<WorkspaceMemberAccess member={members[0]} state={queryLoadState(query)} {...controls} />
			{dialogs}
		</>
	);
}
