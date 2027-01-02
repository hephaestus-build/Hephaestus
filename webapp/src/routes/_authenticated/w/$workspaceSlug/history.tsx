import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { panelState } from "@/lib/panel-state";
import { workspaceToolsOptions } from "@/modules/context/queries/work/work-cache";
import { ConnectedTools } from "@/modules/mentoring/sessions/ConnectedTools";
import { HistoryContainer } from "@/modules/mentoring/sessions/HistoryContainer";
import { PERSONAL_READ } from "@/modules/mentoring/sessions/personal-read";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/history")({
	head: pageHead("History"),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: HistoryRoute,
});

function HistoryRoute() {
	const { workspaceSlug } = Route.useParams();
	return (
		<HistoryContainer
			workspaceSlug={workspaceSlug}
			tools={<HistoryTools workspaceSlug={workspaceSlug} />}
		/>
	);
}

function HistoryTools({ workspaceSlug }: { workspaceSlug: string }) {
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
