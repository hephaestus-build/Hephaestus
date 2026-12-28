import { ChevronsUpDownIcon } from "lucide-react";

import { Select, SelectContent, SelectTrigger } from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { useNow } from "@/hooks/use-now";
import { timeZoneLabel, timeZoneOffset } from "@/lib/dates";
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
 * One IANA time zone, shown by its words and its present distance from UTC, which people know when they do
 * not know the city. A search matches both, and the id `America/New_York`.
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
