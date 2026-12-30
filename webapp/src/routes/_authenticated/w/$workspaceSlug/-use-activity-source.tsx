import { getRouteApi } from "@tanstack/react-router";
import type { WorkspaceListItem } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { pageActivitySelection } from "@/areas/work/activity/activity-source";
import { ActivitySourcePicker } from "@/areas/work/activity/ActivitySourcePicker";
import { useSearchState } from "@/lib/search-params";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

export function useActivitySource(workspace: WorkspaceListItem | undefined, search: WorkSearch) {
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
				team: undefined,
				detail: undefined,
			}),
			{ state: true, replace: true },
		);
	}
	const sourcePicker = (
		<ActivitySourcePicker
			choices={selection.choices}
			selected={selection.selected}
			onChange={changeSource}
			onSelectAll={selection.canSelectAll ? () => changeSource() : undefined}
		/>
	);
	return { selection, grammar, provider, sourcePicker };
}
