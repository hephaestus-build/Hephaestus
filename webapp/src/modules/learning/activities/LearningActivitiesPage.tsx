import type { LearningActivity } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";

import { findsAll } from "@/modules/learning/entry/entry-words";
import { type EntryLink, EntryRows } from "@/modules/learning/entry/EntryRows";
import { LearningList } from "@/modules/learning/entry/LearningList";

export interface LearningActivitiesPageProps {
	/** By name. */
	state: PanelState<{ activities: readonly LearningActivity[] }>;
	search: string;
	onSearchChange: (search: string) => void;
	/** A link without content to the page of an entry. */
	entryLink: EntryLink;
}

/** Every activity of the workspace. The search also finds one by what it helps with. */
export function LearningActivitiesPage({
	state,
	search,
	onSearchChange,
	entryLink,
}: LearningActivitiesPageProps) {
	const activities = state.status === "ready" ? state.activities : [];
	const shown = activities.filter(({ name, summary, helpsWith }) =>
		findsAll(search, [name, summary, ...helpsWith.map((outcome) => outcome.name)]),
	);
	return (
		<LearningList
			description="Small things to try in the work that you do anyway."
			what="activities"
			state={state}
			empty={activities.length === 0}
			noMatch={shown.length === 0}
			search={search}
			onSearchChange={onSearchChange}
			onClear={() => onSearchChange("")}
		>
			<EntryRows
				label="Activities"
				entries={shown.map(({ key, name, summary, minutes }) => ({
					key,
					kind: "ACTIVITY",
					type: "ACTIVITY",
					name,
					state: "ACTIVE",
					summary,
					minutes,
					source: null,
				}))}
				entryLink={entryLink}
			/>
		</LearningList>
	);
}
