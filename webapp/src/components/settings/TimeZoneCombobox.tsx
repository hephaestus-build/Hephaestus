import { ChevronsUpDownIcon } from "lucide-react";

import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxIcon,
	ComboboxItem,
	ComboboxItemIndicator,
	ComboboxList,
	ComboboxSearchInput,
	ComboboxTrigger,
} from "@/components/ui/combobox";

export interface TimeZoneComboboxProps {
	/** The trigger's id, for the field label. */
	id: string;
	/** An IANA time zone id. */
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
		<Combobox
			items={zones}
			value={value}
			onValueChange={(zone, details) => {
				if (savesOnChange) {
					details.cancel();
				}
				if (zone !== null && zone !== value) {
					onChange(zone);
				}
			}}
			disabled={disabled}
			itemToStringLabel={(zone) => zone}
			itemToSearchText={(zone) => zone.replaceAll("_", " ")}
		>
			<ComboboxTrigger id={id} className="w-full justify-between font-normal @md/field-group:w-56">
				<span className="truncate">{value}</span>
				<ComboboxIcon>
					<ChevronsUpDownIcon className="size-4 shrink-0 opacity-50" />
				</ComboboxIcon>
			</ComboboxTrigger>
			<ComboboxContent align="start" className="min-w-72" aria-label="Time zones">
				<ComboboxSearchInput placeholder="Search time zones…" aria-label="Search time zones" />
				<ComboboxEmpty>No time zones found.</ComboboxEmpty>
				<span id={`${id}-list-label`} className="sr-only">
					Time zones
				</span>
				<ComboboxList aria-labelledby={`${id}-list-label`}>
					{(zone: string) => (
						<ComboboxItem key={zone} value={zone}>
							<span className="truncate">{zone}</span>
							<ComboboxItemIndicator />
						</ComboboxItem>
					)}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
	);
}
