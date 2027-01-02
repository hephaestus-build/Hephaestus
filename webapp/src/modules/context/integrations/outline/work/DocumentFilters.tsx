import type { OutlineCollectionRow } from "@/api/types.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { ReferenceFilterPill } from "@/components/patterns/results/ReferenceFilterPill";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { formatCalendarDate } from "@/lib/dates";

import type { OutlineFilter } from "@/modules/context/queries/work/outline-filter";

const COMMENTS = [
	{ value: "any", label: "Any comments" },
	{ value: "unresolved", label: "Unresolved comments" },
	{ value: "none", label: "No unresolved comments" },
] as const;

type Comments = (typeof COMMENTS)[number]["value"];

function commentsOf({ unresolved }: OutlineFilter): Comments {
	if (unresolved === undefined) {
		return "any";
	}
	return unresolved ? "unresolved" : "none";
}

export interface DocumentFiltersProps {
	/** The collections that the reader can open, by name. */
	collections: readonly OutlineCollectionRow[];
	filter: OutlineFilter;
	onChange: (filter: Partial<OutlineFilter>) => void;
}

/** What narrows a list of Outline documents: their collections, their comments and their last edit. */
export function DocumentFilters({ collections, filter, onChange }: DocumentFiltersProps) {
	return (
		<>
			{collections.length > 0 && (
				<FacetMultiSelect
					title="Collection"
					size="sm"
					options={collections.map(({ id, name }) => ({
						value: id,
						label: name ?? "Unnamed collection",
					}))}
					selected={filter.collection ?? []}
					onChange={(collection) =>
						onChange({ collection: collection.length > 0 ? collection : undefined })
					}
				/>
			)}
			<Select
				items={COMMENTS}
				value={commentsOf(filter)}
				onValueChange={requireSelection((value) =>
					onChange({ unresolved: value === "any" ? undefined : value === "unresolved" }),
				)}
			>
				<SelectTrigger aria-label="Comments" size="sm" className="font-normal">
					<SelectValue />
				</SelectTrigger>
				<SelectContent align="start" aria-label="Comments">
					{COMMENTS.map(({ value, label }) => (
						<SelectItem key={value} value={value}>
							{label}
						</SelectItem>
					))}
				</SelectContent>
			</Select>
			{filter.anytime === true && (
				<ReferenceFilterPill
					label="Edited"
					value="at any time"
					onClear={() => onChange({ anytime: undefined })}
				/>
			)}
			{filter.quietSince !== undefined && (
				<ReferenceFilterPill
					label="Not edited since"
					value={formatCalendarDate(new Date(filter.quietSince))}
					onClear={() => onChange({ quietSince: undefined })}
				/>
			)}
		</>
	);
}
