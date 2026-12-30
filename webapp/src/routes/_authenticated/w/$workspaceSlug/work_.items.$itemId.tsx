import { createFileRoute } from "@tanstack/react-router";
import { entryLabel } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";
import { WorkItem } from "./-WorkItem";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/work_/items/$itemId")({
	remountDeps: ({ params }) => params,
	head: pageHead(entryLabel("activity")),
	component: WorkItemRoute,
});

function WorkItemRoute() {
	return <WorkItem {...Route.useParams()} />;
}
