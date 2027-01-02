import { noop, type QueryClient } from "@tanstack/react-query";

import type { WorkspaceMembership } from "@/api/types.gen";
import { memberSetupOptions } from "@/modules/organizations/membership/member-setup-cache";
import {
	ownMembershipOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
import { serverUnreachable } from "@/runtime/auth/guard";

/**
 * Revalidate stale membership before navigation. A refusal is no membership, so it grants no access;
 * a server that cannot answer reaches the router error surface instead of a verdict on the reader.
 */
export async function resolveWorkspaceMembership(
	queryClient: QueryClient,
	workspaceSlug: string,
): Promise<WorkspaceMembership | null> {
	try {
		return await queryClient.query(ownMembershipOptions(workspaceSlug));
	} catch (error) {
		if (serverUnreachable(error)) {
			throw error;
		}
		return null;
	}
}

// A gate decides on one answer; a retry would only hold the navigation back.
export const workspaceListGateOptions = () => ({ ...workspaceListOptions(), retry: false });
export const memberOnboardingGateOptions = (workspaceSlug: string) => ({
	...memberSetupOptions(workspaceSlug),
	retry: false,
});

/** Whether the workspace gate sends a member who has not finished setup to it. Owners must be able to repair setup. */
export function onboardingGateApplies(workspaceSlug: string, pathname: string): boolean {
	const base = `/w/${encodeURIComponent(workspaceSlug)}`;
	return pathname !== `${base}/onboarding` && !pathname.startsWith(`${base}/admin`);
}

async function startWorkspaceReads(
	queryClient: QueryClient,
	workspace: { slug: string; pathname: string } | undefined,
) {
	const listed = await queryClient.query(workspaceListGateOptions());
	const item =
		workspace === undefined
			? undefined
			: listed.find(({ workspaceSlug }) => workspaceSlug === workspace.slug);
	if (workspace === undefined || item === undefined) {
		return;
	}
	await Promise.all([
		queryClient.query(ownMembershipOptions(workspace.slug)),
		// A suspended workspace has no setup to finish: its gate sends the admin to its settings.
		item.status === "ACTIVE" && onboardingGateApplies(workspace.slug, workspace.pathname)
			? queryClient.query(memberOnboardingGateOptions(workspace.slug))
			: undefined,
	]);
}

/**
 * Starts the reads that the workspace gates under `_authenticated` await, instead of one level at a
 * time: the router runs a route's `beforeLoad` only after its parent's has finished. Call it only once
 * the reader's consent is recorded, since no protected read leaves before then. A workspace's own reads
 * wait until the list names it, because the server answers them with a 401 for some readers who are not
 * members, and a 401 starts session recovery. The gate that awaits a read reports its failure, so a
 * failure here is dropped.
 */
export function startGateReads(
	queryClient: QueryClient,
	workspace: { slug: string; pathname: string } | undefined,
) {
	void startWorkspaceReads(queryClient, workspace).catch(noop);
}
