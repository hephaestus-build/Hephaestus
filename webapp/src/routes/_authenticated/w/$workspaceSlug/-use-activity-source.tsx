import type { ProviderReference } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { activitySelection } from "@/areas/work/activity/activity-source";
import { ActivitySourcePicker } from "@/areas/work/activity/ActivitySourcePicker";
import { useSearchState } from "@/lib/search-params";

export function useActivitySource(
	sites: readonly ProviderReference[] | undefined,
	requested?: string,
	paths?: readonly string[],
	allowAll = false,
) {
	const setSearch = useSearchState();
	const selection = activitySelection(sites ?? [], requested, paths, allowAll);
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
