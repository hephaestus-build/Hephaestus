import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { panelState } from "@/lib/panel-state";
import { workspaceToolsOptions } from "@/modules/context/queries/work/work-cache";
import { ConnectedTools } from "@/modules/mentoring/sessions/ConnectedTools";
import { HephaestusActivityContainer } from "@/modules/mentoring/sessions/HephaestusActivityContainer";
import { PERSONAL_READ } from "@/modules/mentoring/sessions/personal-read";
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
