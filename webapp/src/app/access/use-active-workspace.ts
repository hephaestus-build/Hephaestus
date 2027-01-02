import { useQuery } from "@tanstack/react-query";
import { useParams, useSearch } from "@tanstack/react-router";

import type { WorkspaceListItem } from "@/api/types.gen";
import { readInFlight } from "@/lib/panel-state";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { useAuth } from "@/runtime/auth/AuthContext";

/**
 * The workspace to open when no address names one: the first active one. A suspended workspace, which
 * only its admins find, opens only when it is the reader's only workspace.
 */
export function defaultWorkspace(workspaces: readonly WorkspaceListItem[]) {
	return workspaces.find((workspace) => workspace.status === "ACTIVE") ?? workspaces[0];
}

/** Shared so an unloaded query keeps the same `workspaces` identity across renders. */
const NO_WORKSPACES: WorkspaceListItem[] = [];

export function useActiveWorkspaceSlug() {
	const { isAuthenticated, isLoading: authLoading } = useAuth();
	const query = useQuery({
		...workspaceListOptions(),
		enabled: isAuthenticated && !authLoading,
	});
	const workspaces = Array.isArray(query.data) ? query.data : NO_WORKSPACES;
	const chromeContext = useSearch({ strict: false, select: (search) => search.chromeWorkspace });
	const contextWorkspace = workspaces.find(
		(workspace) => workspace.workspaceSlug === chromeContext,
	);
	const urlSlug = useParams({ strict: false, select: (params) => params.workspaceSlug });
	// An instance admin administers a workspace that the list leaves out. A workspace the account has
	// no part in is no active workspace: its members-only reads, the Hephaestus chat and the feedback
	// menu would all be refused.
	const unlisted =
		urlSlug !== undefined &&
		query.isSuccess &&
		!workspaces.some((item) => item.workspaceSlug === urlSlug);
	const workspaceSlug = unlisted ? undefined : urlSlug;
	// Global settings and instance administration carry member chrome in validated URL context.
	// `workspaceSlug` stays the only source for workspace-scoped data; an unknown context cannot
	// select another member workspace.
	const chromeWorkspaceSlug = unlisted
		? undefined
		: (workspaceSlug ??
			(chromeContext === undefined
				? defaultWorkspace(workspaces)?.workspaceSlug
				: contextWorkspace?.workspaceSlug));
	const chromeWorkspace = workspaces.find(
		(workspace) => workspace.workspaceSlug === chromeWorkspaceSlug,
	);

	return {
		workspaceSlug,
		chromeWorkspaceSlug,
		chromeWorkspace,
		workspaces,
		isLoading: authLoading || query.isLoading,
		error: query.error,
		retryPending: readInFlight(query),
	};
}
