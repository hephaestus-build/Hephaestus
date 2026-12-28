import { lazyFn } from "@tanstack/react-router";

import type { WorkspaceRouteAccess } from "@/lib/workspace-route-access";

export const workspaceAdminAccess = {
	role: "ADMIN",
	instanceAdmin: true,
} satisfies WorkspaceRouteAccess;

export const requireWorkspaceAdmin = lazyFn(
	async () => import("./-workspace-admin-check"),
	"requireWorkspaceAdmin",
);
