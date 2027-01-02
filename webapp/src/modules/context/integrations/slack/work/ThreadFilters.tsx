import type { SlackChannel } from "@/api/types.gen";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { nonEmpty } from "@/lib/search-params";

import type { SlackFilter } from "@/modules/context/queries/work/slack-filter";

const REPLIES = [
	{ value: "any", label: "Any replies" },
	{ value: "none", label: "No reply yet" },
	{ value: "answered", label: "With a reply" },
] as const;

type Replies = (typeof REPLIES)[number]["value"];

function repliesOf({ answered }: SlackFilter): Replies {
	if (answered === undefined) {
		return "any";
	}
	return answered ? "answered" : "none";
}

export interface ThreadFiltersProps {
	/** The channels in which the reader can read threads, by name. */
	channels: readonly SlackChannel[];
	filter: SlackFilter;
	onChange: (filter: Partial<SlackFilter>) => void;
}

/** What narrows a list of Slack threads: their channels, and whether somebody replied. */
export function ThreadFilters({ channels, filter, onChange }: ThreadFiltersProps) {
	return (
		<>
			{(channels.length > 0 || filter.channel !== undefined) && (
				<FacetMultiSelect
					title="Channel"
					size="sm"
					options={channels.map(({ id, name }) => ({ value: id, label: `#${name}` }))}
					selected={filter.channel ?? []}
					onChange={(channel) => onChange({ channel: nonEmpty(channel) })}
					unknownLabel="Unknown channel"
				/>
			)}
			<Select
				items={REPLIES}
				value={repliesOf(filter)}
				onValueChange={requireSelection((value) =>
					onChange({ answered: value === "any" ? undefined : value === "answered" }),
				)}
			>
				<SelectTrigger aria-label="Replies" size="sm" className="font-normal">
					<SelectValue />
				</SelectTrigger>
				<SelectContent align="start" aria-label="Replies">
					{REPLIES.map(({ value, label }) => (
						<SelectItem key={value} value={value}>
							{label}
						</SelectItem>
					))}
				</SelectContent>
			</Select>
		</>
	);
}
