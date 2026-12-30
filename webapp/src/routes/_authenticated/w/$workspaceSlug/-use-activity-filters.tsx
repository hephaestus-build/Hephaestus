import { getRouteApi } from "@tanstack/react-router";
import type { WorkspaceListItem } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { isWorkspaceTeam, pageActivitySelection } from "@/areas/work/activity/activity-source";
import { ActivityToolFilter } from "@/areas/work/activity/ActivityToolFilter";
import { useSearchState } from "@/lib/search-params";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

export function useActivityFilters(workspace: WorkspaceListItem | undefined, search: WorkSearch) {
	const setSearch = useSearchState();
	const { grants } = Route.useRouteContext();
	const selection = pageActivitySelection(workspace?.activitySources ?? [], search, [
		...(workspace?.workSources ?? []),
		...grants,
	]);
	const provider = selection.selected?.provider;
	const grammar = useActivityGrammar(provider);
	function changeSource(source?: string) {
		void setSearch(
			(previous) => ({
				...previous,
				source,
				repo: undefined,
				team: search.team !== undefined && isWorkspaceTeam(search.team) ? search.team : undefined,
				detail: undefined,
			}),
			{ state: true, replace: true },
		);
	}
	const toolFilter = (
		<ActivityToolFilter
			choices={selection.choices}
			selected={selection.selected}
			onChange={changeSource}
		/>
	);
	return { selection, grammar, provider, toolFilter };
}
