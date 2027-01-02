import type { LearningResource } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";

import { findsAll } from "@/modules/learning/entry/entry-words";
import { type EntryLink, EntryRows } from "@/modules/learning/entry/EntryRows";
import { LearningList } from "@/modules/learning/entry/LearningList";
import type { ResourceType } from "./resources-search";
import { ResourceTypeFilter } from "./ResourceTypeFilter";

export interface LearningResourcesPageProps {
	/** By name. */
	state: PanelState<{ resources: readonly LearningResource[] }>;
	/** Undefined shows each type. */
	type?: ResourceType;
	onTypeChange: (type: ResourceType | undefined) => void;
	search: string;
	onSearchChange: (search: string) => void;
	/** Removes the search and the type. */
	onClear: () => void;
	/** A link without content to the page of an entry. */
	entryLink: EntryLink;
}

/** Every resource of the workspace, of each type or of one. Only the types that are there can be chosen. */
export function LearningResourcesPage({
	state,
	type,
	onTypeChange,
	search,
	onSearchChange,
	onClear,
	entryLink,
}: LearningResourcesPageProps) {
	const resources = state.status === "ready" ? state.resources : [];
	const shown = resources
		.filter((resource) => type === undefined || resource.type === type)
		.filter(({ name, summary, helpsWith }) =>
			findsAll(search, [name, summary, ...helpsWith.map((entry) => entry.name)]),
		);
	return (
		<LearningList
			description="What to read when you need it: how your team works, guides, examples and cases."
			what="resources"
			state={state}
			empty={resources.length === 0}
			noMatch={shown.length === 0}
			search={search}
			onSearchChange={onSearchChange}
			onClear={onClear}
			filter={
				<ResourceTypeFilter
					present={resources.map((resource) => resource.type)}
					type={type}
					onTypeChange={onTypeChange}
				/>
			}
		>
			<EntryRows
				label="Resources"
				entries={shown.map((resource) => ({
					key: resource.key,
					kind: "RESOURCE",
					type: resource.type,
					name: resource.name,
					state: "ACTIVE",
					summary: resource.summary,
					minutes: null,
					source: resource.source,
				}))}
				entryLink={entryLink}
				showType
			/>
		</LearningList>
	);
}
