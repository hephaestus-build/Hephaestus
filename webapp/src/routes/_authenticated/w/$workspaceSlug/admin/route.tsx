import { createFileRoute, Outlet } from "@tanstack/react-router";

import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	component: Outlet,
});
