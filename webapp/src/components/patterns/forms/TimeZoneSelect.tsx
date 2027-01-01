import { ChevronsUpDownIcon } from "lucide-react";

import { Select, SelectContent, SelectTrigger } from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { timeZoneLabel, timeZoneOffset } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { hasText } from "@/lib/text";

export interface TimeZoneSelectProps {
	/** The trigger's id, for the field label. */
	id: string;
	/** An IANA time zone id. Empty before the reader chose one. */
	value: string;
	zones: readonly string[];
	disabled?: boolean;
	/** A save is on its way to the server. The trigger keeps its focus, and the zone cannot change. */
	pending?: boolean;
	savesOnChange?: boolean;
	onChange: (timeZone: string) => void;
}

const HOUR_MS = 3_600_000;

/**
 * A choice of one IANA time zone, shown by its words and its present distance from UTC.
 *
 * **Use it** wherever a person sets a time zone, so each place searches and names zones the same way.
 * **Not for** another long list: use `Select` with `SelectInput`.
 *
 * A search matches the name, the distance from UTC and the id, such as `America/New_York`. While `pending`,
 * the trigger keeps its focus and the zone cannot change. An empty `value` means that nobody chose a zone yet.
 */
export function TimeZoneSelect({
	id,
	value,
	zones,
	disabled = false,
	pending = false,
	savesOnChange = false,
	onChange,
}: TimeZoneSelectProps) {
	// By the hour: an offset changes at most twice a year, and there are over 400 to read.
	const hour = Math.floor(useNow() / HOUR_MS) * HOUR_MS;
	const items = zones.map((zone) => ({
		value: zone,
		label:
			zone === "UTC" ? zone : `${timeZoneLabel(zone)} (${timeZoneOffset(zone, new Date(hour))})`,
		keywords: [zone],
	}));
	return (
		<Select
			id={id}
			items={items}
			value={hasText(value) ? value : null}
			onValueChange={(zone, details) => {
				if (savesOnChange) {
					details.cancel();
				}
				if (zone !== null && zone !== value) {
					onChange(zone);
				}
			}}
			disabled={disabled}
			readOnly={pending}
		>
			<SelectTrigger
				pending={pending}
				icon={
					<ChevronsUpDownIcon
						aria-hidden
						className="size-4 shrink-0 text-muted-foreground opacity-50"
					/>
				}
				className="w-full justify-between font-normal @md/field-group:w-56"
			>
				<span className="truncate">
					{hasText(value)
						? (items.find((item) => item.value === value)?.label ?? timeZoneLabel(value))
						: "Choose a time zone"}
				</span>
			</SelectTrigger>
			<SelectContent
				align="start"
				alignItemWithTrigger={false}
				className="min-w-72"
				aria-label="Time zones"
			>
				<SelectInput placeholder="Search time zones…" aria-label="Search time zones" />
				<SelectEmpty>No time zones found.</SelectEmpty>
				<SelectList aria-label="Time zones" />
			</SelectContent>
		</Select>
	);
}
