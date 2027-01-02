import { createFileRoute, Outlet } from "@tanstack/react-router";

import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices")({
	head: workspaceAdminHead("Practices"),
	component: Outlet,
});
