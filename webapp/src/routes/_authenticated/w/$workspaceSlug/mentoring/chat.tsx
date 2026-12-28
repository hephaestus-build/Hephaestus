import { createFileRoute, lazyRouteComponent } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring/chat")({
	head: workspaceAdminHead(PAGE_LABELS["mentoring-chat"]),
	component: lazyRouteComponent(async () => import("./-ChatRoute"), "ChatRoute"),
});
