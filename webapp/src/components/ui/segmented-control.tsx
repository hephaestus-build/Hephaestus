import {
	SegmentedControl as SegmentedControlPrimitive,
	SegmentedControlIndicator,
	SegmentedControlItem as SegmentedControlItemPrimitive,
} from "@ui-sdk/react/segmented-control";
import type { ComponentProps, ReactNode } from "react";

import { partClass } from "@/components/ui/part-class";

/**
 * One choice at a time. The indicator moves to the selected item.
 *
 * **Use it** to switch between two to five views or settings that apply at once, like a time range.
 * **Not for** a choice that a form submits, or more than five options: use `RadioGroup` or `Select`.
 *
 * Use short labels. Set orientation to vertical to stack choices. Inside a toolbar, use Space or Enter to select the focused item.
 *
 * [APG radio group](https://www.w3.org/WAI/ARIA/apg/patterns/radio/) · [UI SDK](https://ui-sdk.dev/docs/react/components/segmented-control)
 */
function SegmentedControl<Value extends string>({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof SegmentedControlPrimitive<Value>>, "children"> & {
	children?: ReactNode;
}) {
	return (
		<SegmentedControlPrimitive<Value>
			className={partClass(
				"relative inline-flex min-h-8 w-fit max-w-full items-stretch gap-0.5 data-vertical:flex-col rounded-lg bg-muted p-0.5 data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			{/* Placed by the checked item's own box, so it still fits when a narrow row wraps the labels. */}
			<SegmentedControlIndicator className="absolute top-0 left-0 h-(--segmented-control-indicator-height) w-(--segmented-control-indicator-width) translate-x-(--segmented-control-indicator-left) translate-y-(--segmented-control-indicator-top) rounded-md bg-background shadow-sm ring-1 ring-foreground/10 transition-[translate,width,height] duration-150 ease-out not-data-visible:hidden motion-reduce:transition-none dark:bg-input/50 forced-colors:border-2" />
			{children}
		</SegmentedControlPrimitive>
	);
}

/** One choice. Its `value` is what `onValueChange` reports when a person checks it. */
function SegmentedControlItem({
	className,
	...props
}: ComponentProps<typeof SegmentedControlItemPrimitive>) {
	return (
		<SegmentedControlItemPrimitive
			className={partClass(
				"relative inline-flex min-h-7 min-w-0 items-center justify-center gap-1 rounded-md px-2.5 py-1 text-center text-sm wrap-anywhere leading-tight font-medium text-muted-foreground outline-none transition-colors hover:text-foreground focus-visible:outline-1 focus-visible:outline-ring focus-visible:ring-3 focus-visible:ring-focus-halo data-checked:text-foreground data-disabled:pointer-events-none [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		/>
	);
}

export { SegmentedControl, SegmentedControlItem };
