import type { ChangeDetails } from "@ui-sdk/core";
import type { ReactNode } from "react";

import { cn } from "cn";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { hasText } from "@/lib/text";

export interface FilterOption<TValue extends string> {
	value: TValue;
	label: string;
	/** Noninteractive display of the label. Keep the text for search and accessible names. */
	content?: ReactNode;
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

/**
 * One filter with a few values that exclude each other: a segmented control on a wide page and a select on a phone.
 *
 * **Use it** for two to five values that all fit in one row, such as a status or a period.
 * **Not for** several values at once or a long list: use `FacetMultiSelect`. Not for views with their own content: use `Tabs`.
 *
 * `value` is undefined when the page shows none of the options, such as a custom range. A short label in
 * the row keeps its full name for a screen reader.
 */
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
					<SelectValue placeholder={label}>
						{options.find((option) => option.value === value)?.content}
					</SelectValue>
				</SelectTrigger>
				<SelectContent aria-label={label}>
					{options.map((option) => (
						<SelectItem key={option.value} value={option.value} label={option.label}>
							{option.content ?? option.label}
						</SelectItem>
					))}
				</SelectContent>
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
						{option.shortLabel ?? option.content ?? option.label}
						{hasText(option.srSuffix) && <span className="sr-only"> {option.srSuffix}</span>}
					</SegmentedControlItem>
				))}
			</SegmentedControl>
		</div>
	);
}
