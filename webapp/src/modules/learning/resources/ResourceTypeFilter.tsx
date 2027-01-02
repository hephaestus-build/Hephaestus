import { FilterToggle } from "@/components/patterns/results/FilterToggle";

import { typePlural } from "@/modules/learning/entry/entry-words";
import { RESOURCE_TYPES, type ResourceType } from "./resources-search";

export interface ResourceTypeFilterProps {
	/** The types of the entries in the list. Only these can be chosen. */
	present: readonly string[];
	/** Undefined shows each type. */
	type: ResourceType | undefined;
	onTypeChange: (type: ResourceType | undefined) => void;
}

/** One type of resource, or all. Nothing when there is only one to choose. */
export function ResourceTypeFilter({ present, type, onTypeChange }: ResourceTypeFilterProps) {
	const types = RESOURCE_TYPES.filter((known) => known === type || present.includes(known));
	return (
		types.length > 1 && (
			<FilterToggle
				label="Type"
				value={type ?? "ALL"}
				onChange={(next) => onTypeChange(next === "ALL" ? undefined : next)}
				options={[
					{ value: "ALL" as const, label: "All" },
					...types.map((value) => ({ value, label: typePlural(value) })),
				]}
			/>
		)
	);
}
