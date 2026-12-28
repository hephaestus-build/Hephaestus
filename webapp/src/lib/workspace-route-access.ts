import type { StaticDataRouteOption } from "@tanstack/react-router";

import type { WorkspaceRole } from "@/lib/workspace-roles";

export interface WorkspaceRouteAccess {
	role: WorkspaceRole;
	instanceAdmin: boolean;
	suspended?: boolean;
}

declare module "@tanstack/react-router" {
	interface StaticDataRouteOption {
		workspaceAccess?: WorkspaceRouteAccess;
	}
}

/** What the innermost page that names its access needs. */
export function workspaceRouteAccess(matches: readonly { staticData: StaticDataRouteOption }[]) {
	return matches.flatMap(({ staticData }) => staticData.workspaceAccess ?? []).at(-1) ?? null;
}
