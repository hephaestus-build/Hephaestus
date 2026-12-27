import { ChevronsUpDownIcon } from "lucide-react";

import { Select, SelectContent, SelectItem, SelectTrigger } from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { hasText } from "@/lib/text";

export interface TimeZoneComboboxProps {
	/** The trigger's id, for the field label. */
	id: string;
	/** An IANA time zone id. Empty before the reader chose one. */
	value: string;
	zones: readonly string[];
	disabled?: boolean;
	savesOnChange?: boolean;
	onChange: (timeZone: string) => void;
}

/** One IANA time zone, searched by its words: "new york" finds America/New_York. */
export function TimeZoneCombobox({
	id,
	value,
	zones,
	disabled = false,
	savesOnChange = false,
	onChange,
}: TimeZoneComboboxProps) {
	return (
		<Select
			id={id}
			items={zones.map((zone) => ({
				value: zone,
				label: zone,
				keywords: [zone.replaceAll("_", " ")],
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
				<span className="truncate">{hasText(value) ? value : "Choose a time zone"}</span>
			</SelectTrigger>
			<SelectContent
				align="start"
				alignItemWithTrigger={false}
				className="min-w-72"
				aria-label="Time zones"
			>
				<SelectInput placeholder="Search time zones…" aria-label="Search time zones" />
				<SelectEmpty>No time zones found.</SelectEmpty>
				<SelectList aria-label="Time zones">
					{zones.map((zone) => (
						<SelectItem key={zone} value={zone}>
							<span className="truncate">{zone}</span>
						</SelectItem>
					))}
				</SelectList>
			</SelectContent>
		</Select>
	);
}
