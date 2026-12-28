import { createFileRoute, Outlet } from "@tanstack/react-router";

import { requireWorkspaceAdmin } from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin")({
	beforeLoad: requireWorkspaceAdmin,
	component: Outlet,
});
