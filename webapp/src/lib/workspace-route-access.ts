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

export function workspaceRouteAccess(matches: readonly { staticData: StaticDataRouteOption }[]) {
	for (let index = matches.length - 1; index >= 0; index -= 1) {
		const access = matches[index]?.staticData.workspaceAccess;
		if (access !== undefined) {
			return access;
		}
	}
	return null;
}
