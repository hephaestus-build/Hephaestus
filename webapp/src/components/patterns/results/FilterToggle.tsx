import type { ChangeDetails } from "@ui-sdk/core";

import { cn } from "cn";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { hasText } from "@/lib/text";

export interface FilterOption<TValue extends string> {
	value: TValue;
	label: string;
	/** Shorter text for the toggle row, where horizontal space is the constraint. */
	shortLabel?: string;
	/** Appended to the accessible name so a shortened chip still names the filter in full. */
	srSuffix?: string;
}

export interface FilterToggleProps<TValue extends string> {
	label: string;
	options: readonly FilterOption<TValue>[];
	/** Undefined when what the page shows is none of the options, such as a custom date range. */
	value: TValue | undefined;
	/** `details` is UI SDK's: its `source` says how the change came, and `cancel()` refuses it. */
	onChange: (value: TValue, details: ChangeDetails) => void;
	className?: string;
}

/** One filter, as a select on a narrow viewport and a segmented control on a wide one. */
export function FilterToggle<TValue extends string>({
	label,
	options,
	value,
	onChange,
	className,
}: FilterToggleProps<TValue>) {
	return (
		<div className={cn("max-w-full min-w-0", className)}>
			<Select items={options} value={value ?? null} onValueChange={requireSelection(onChange)}>
				<SelectTrigger className="w-full sm:hidden" aria-label={label}>
					<SelectValue placeholder={label} />
				</SelectTrigger>
				<SelectContent aria-label={label} />
			</Select>
			<SegmentedControl
				value={value ?? null}
				onValueChange={(next, details) => {
					if (next !== null) {
						onChange(next, details);
					}
				}}
				aria-label={label}
				className="hidden sm:inline-flex"
			>
				{options.map((option) => (
					<SegmentedControlItem key={option.value} value={option.value}>
						{option.shortLabel ?? option.label}
						{hasText(option.srSuffix) && <span className="sr-only"> {option.srSuffix}</span>}
					</SegmentedControlItem>
				))}
			</SegmentedControl>
		</div>
	);
}
