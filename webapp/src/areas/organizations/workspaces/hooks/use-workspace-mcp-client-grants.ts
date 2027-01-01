import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	listMcpClientGrantsOptions,
	listMcpClientGrantsQueryKey,
	revokeMcpClientGrantMutation,
} from "@/api/@tanstack/react-query.gen";
import { accountName } from "@/domain/people/account-name";
import { problemStatusOf } from "@/lib/problem-detail";

import type { WorkspaceMcpClientGrantsSectionProps } from "@/areas/organizations/workspaces/admin/settings/WorkspaceMcpClientGrantsSection";

/**
 * The connected MCP clients of a workspace. Undefined while the instance has MCP clients turned off:
 * the endpoint then does not exist, and the settings page leaves the section out.
 */
export function useWorkspaceMcpClientGrants({
	workspaceSlug,
}: {
	workspaceSlug: string;
}): WorkspaceMcpClientGrantsSectionProps | undefined {
	const queryClient = useQueryClient();
	const options = { path: { workspaceSlug } };
	const grants = useQuery({ ...listMcpClientGrantsOptions(options), retry: false });
	const revoke = useMutation({
		...revokeMcpClientGrantMutation(),
		onSettled: async () => {
			await queryClient.invalidateQueries({ queryKey: listMcpClientGrantsQueryKey(options) });
		},
	});
	if (grants.isError && problemStatusOf(grants.error) === 404) {
		return undefined;
	}
	const { state, data } = retainedRead(grants);
	return {
		state,
		grants: (data ?? []).map((grant) => ({
			id: grant.id,
			clientHost: grant.clientHost,
			clientName: grant.clientName,
			approvedBy: accountName(grant.approvedBy),
			scopes: grant.scopes,
			approvedAt: grant.approvedAt,
			passkeyBacked: grant.passkeyBacked,
			lastUsedAt: grant.lastUsedAt,
			expiresAt: grant.expiresAt,
		})),
		revokeError: revoke.isError ? revoke.error : undefined,
		revokingId: revoke.isPending ? revoke.variables.path.grantId : undefined,
		onRevoke: (grantId) => revoke.mutate({ path: { ...options.path, grantId } }),
	};
}
