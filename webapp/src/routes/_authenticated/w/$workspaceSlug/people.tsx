import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { getAllTeamsOptions } from "@/api/@tanstack/react-query.gen";
import { TeamsPage } from "@/areas/workspaces/teams/TeamsPage";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";
import { hasText } from "@/lib/text";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people")({
	head: pageHead(PAGE_LABELS.teams),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loader: ({ context, params }) => {
		if (context.workspace) {
			prefetchPageRead(
				context.queryClient,
				getAllTeamsOptions({ path: { workspaceSlug: params.workspaceSlug } }),
			);
		}
	},
	component: TeamsContainer,
});

function TeamsContainer() {
	const { workspaceSlug } = useActiveWorkspaceSlug();
	const options = getAllTeamsOptions({ path: { workspaceSlug: workspaceSlug ?? "" } });
	const teamsQuery = useQuery({
		...options,
		enabled: Boolean(workspaceSlug),
	});

	useQueryReadRefusal(options.queryKey, teamsQuery.isError, teamsQuery.error);

	if (!hasText(workspaceSlug)) {
		return <NoWorkspaceContainer />;
	}

	const { data, state } = retainedRead(teamsQuery);
	return (
		<TeamsPage
			teams={data ?? []}
			state={state.status === "ready" ? { status: "ready", refresh: state.refreshFailure } : state}
		/>
	);
}
