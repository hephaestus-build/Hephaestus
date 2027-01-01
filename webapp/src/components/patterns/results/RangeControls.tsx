import type { ReactNode } from "react";

import { usePendingSpinner } from "@/lib/use-pending-spinner";

import { FilterToggle, type FilterOption } from "./FilterToggle";

export interface RangeControlsProps<TRange extends string> {
	/** The ranges the page offers, in the order the toggle shows them. */
	options: readonly FilterOption<TRange>[];
	/** Undefined while the page counts a range that no option names, such as a custom one. */
	range: TRange | undefined;
	onRangeChange: (range: TRange) => void;
	/**
	 * Whether what the page shows is still the previous range's while the one just chosen loads,
	 * which the regions show by draining their colours; this says it in words as well.
	 */
	updating: boolean;
	/** A control after the toggle that picks a range the options do not name: a custom one. */
	children?: ReactNode;
}

/**
 * The period that a page counts, with "Updating…" beside it while the figures of the previous period stand in.
 *
 * **Use it** at the top of a page of figures, when every region counts the same period.
 * **Not for** a filter of one list: use `FilterToggle` or `DateRangeFacet` in a `FilterToolbar`.
 *
 * The words appear only after a moment, so a quick read never flashes them. They are announced. `range`
 * is undefined while the page counts a period that no option names. `children` holds the control for
 * such a custom period.
 */
export function RangeControls<TRange extends string>({
	options,
	range,
	onRangeChange,
	updating,
	children,
}: RangeControlsProps<TRange>) {
	const showUpdating = usePendingSpinner(updating);
	return (
		<div className="flex flex-wrap items-center gap-3">
			{/* Empty, it gives up its gap, so the toggle starts where the row does. */}
			<span role="status" className="text-sm text-muted-foreground empty:-me-3">
				{showUpdating ? "Updating…" : ""}
			</span>
			<FilterToggle
				label="Time range"
				options={options}
				value={range}
				onChange={(next) => onRangeChange(next)}
			/>
			{children}
		</div>
	);
}
