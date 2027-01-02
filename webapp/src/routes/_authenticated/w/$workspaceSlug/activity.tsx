import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { workspaceToolsOptions } from "@/areas/context/items/work-cache";
import { ConnectedTools } from "@/areas/mentoring/conversations/activity/ConnectedTools";
import { HephaestusActivityContainer } from "@/areas/mentoring/conversations/activity/HephaestusActivityContainer";
import { PERSONAL_READ } from "@/areas/mentoring/conversations/activity/personal-read";
import { panelState } from "@/lib/panel-state";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/activity")({
	head: pageHead("Hephaestus activity"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: Activity,
});

function Activity() {
	const { workspaceSlug } = Route.useParams();
	return (
		<HephaestusActivityContainer
			workspaceSlug={workspaceSlug}
			tools={<ActivityTools workspaceSlug={workspaceSlug} />}
		/>
	);
}

function ActivityTools({ workspaceSlug }: { workspaceSlug: string }) {
	const tools = useQuery({ ...workspaceToolsOptions(workspaceSlug), ...PERSONAL_READ });
	return (
		<ConnectedTools
			state={panelState(tools, (data) => ({
				status: "ready" as const,
				tools: data.filter((tool) => tool.connected === true),
			}))}
		/>
	);
}
