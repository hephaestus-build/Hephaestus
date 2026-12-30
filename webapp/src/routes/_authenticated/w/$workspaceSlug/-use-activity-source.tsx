import type { ProviderReference } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { activitySelection } from "@/areas/work/activity/activity-source";
import { ActivitySourcePicker } from "@/areas/work/activity/ActivitySourcePicker";
import { useSearchState } from "@/lib/search-params";

export function useActivitySource(
	sites: readonly ProviderReference[] | undefined,
	requested?: string,
	paths?: readonly string[],
) {
	const setSearch = useSearchState();
	const selection = activitySelection(sites ?? [], requested, paths);
	const provider = selection.selected?.provider;
	const grammar = useActivityGrammar(provider);
	const sourcePicker = (
		<ActivitySourcePicker
			choices={selection.choices}
			selected={selection.selected}
			onChange={(source) => {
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
			}}
		/>
	);
	return { selection, grammar, provider, sourcePicker };
}
