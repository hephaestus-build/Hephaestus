import { ChevronsUpDownIcon } from "lucide-react";

import { Select, SelectContent, SelectTrigger } from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { timeZoneLabel } from "@/lib/dates";
import { hasText } from "@/lib/text";

export interface TimeZoneSelectProps {
	/** The trigger's id, for the field label. */
	id: string;
	/** An IANA time zone id. Empty before the reader chose one. */
	value: string;
	zones: readonly string[];
	disabled?: boolean;
	savesOnChange?: boolean;
	onChange: (timeZone: string) => void;
}

/** One IANA time zone, shown and searched by its words. The id `America/New_York` matches too. */
export function TimeZoneSelect({
	id,
	value,
	zones,
	disabled = false,
	savesOnChange = false,
	onChange,
}: TimeZoneSelectProps) {
	return (
		<Select
			id={id}
			items={zones.map((zone) => ({
				value: zone,
				label: timeZoneLabel(zone),
				keywords: [zone],
			}))}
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
		>
			<SelectTrigger
				icon={
					<ChevronsUpDownIcon
						aria-hidden
						className="size-4 shrink-0 text-muted-foreground opacity-50"
					/>
				}
				className="w-full justify-between font-normal @md/field-group:w-56"
			>
				<span className="truncate">
					{hasText(value) ? timeZoneLabel(value) : "Choose a time zone"}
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
