import { createFileRoute } from "@tanstack/react-router";

import { HephaestusActivityContainer } from "@/areas/mentoring/conversations/activity/HephaestusActivityContainer";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/activity")({
	head: pageHead("Hephaestus activity"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: Activity,
});

function Activity() {
	const { workspaceSlug } = Route.useParams();
	return <HephaestusActivityContainer workspaceSlug={workspaceSlug} />;
}
