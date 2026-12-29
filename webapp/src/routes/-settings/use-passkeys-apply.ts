import { useQueries, useQuery } from "@tanstack/react-query";

import { getPasskeyStatusOptions } from "@/api/@tanstack/react-query.gen";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

/**
 * Passkeys protect only administration. A person who administers nothing sees them only to manage the
 * ones they have, such as after they lost a role.
 */
export function usePasskeysApply() {
	const { isAppAdmin } = useAuth();
	const { workspaces } = useActiveWorkspaceSlug();
	const status = useQuery(getPasskeyStatusOptions());
	const administers = useQueries({
		queries: isAppAdmin
			? []
			: workspaces.map(({ workspaceSlug }) => workspaceMembershipQueryOptions(workspaceSlug)),
		combine: (memberships) =>
			memberships.some(({ data }) => hasMinimumWorkspaceRole(data?.role, "ADMIN")),
	});
	return (
		isAppAdmin ||
		administers ||
		status.data?.recoveryRequired === true ||
		(status.data?.credentials.length ?? 0) > 0 ||
		// The section shows the failed read with its Retry.
		(status.isError && status.data === undefined)
	);
}
