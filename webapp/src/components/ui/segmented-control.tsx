import {
	SegmentedControl as SegmentedControlPrimitive,
	SegmentedControlIndicator,
	SegmentedControlItem as SegmentedControlItemPrimitive,
} from "@ui-sdk/react/segmented-control";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { partClass } from "@/components/ui/part-class";

const TRACK =
	"relative inline-flex min-h-8 w-fit max-w-full items-stretch gap-0.5 rounded-lg bg-muted p-0.5";
const ITEM =
	"relative inline-flex min-h-7 min-w-0 items-center justify-center gap-1 rounded-md px-2.5 py-1 text-center text-sm wrap-anywhere font-medium text-muted-foreground outline-none transition-colors hover:text-foreground focus-visible:outline-1 focus-visible:outline-ring focus-visible:ring-3 focus-visible:ring-focus-halo [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4";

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
			className={partClass(cn(TRACK, "data-disabled:opacity-50 data-vertical:flex-col"), className)}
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
				cn(ITEM, "data-checked:text-foreground data-disabled:pointer-events-none"),
				className,
			)}
			{...props}
		/>
	);
}

/**
 * The look of SegmentedControl for two to five views that each have an address, such as a grouping
 * in the search of the page. Each choice is a link, so a reader can open it in a new tab or copy it.
 *
 * It is a navigation landmark: name it with `aria-label` or `aria-labelledby`, and give it the
 * `currentId` of the view that the page shows. Where the choice has no address, use SegmentedControl.
 */
function SegmentedLinks({ className, ...props }: ComponentProps<typeof CurrentList>) {
	return (
		<CurrentList kind="page" render={<nav />} className={partClass(TRACK, className)} {...props} />
	);
}

/** One view. Pass a link without content as `render`, such as a router link, and a unique `itemId`. */
function SegmentedLink({ className, ...props }: ComponentProps<typeof CurrentListItem>) {
	return (
		<CurrentListItem
			className={partClass(
				cn(
					ITEM,
					"data-current:bg-background data-current:text-foreground data-current:shadow-sm data-current:ring-1 data-current:ring-foreground/10 dark:data-current:bg-input/50 forced-colors:data-current:border-2",
				),
				className,
			)}
			{...props}
		/>
	);
}

export { SegmentedControl, SegmentedControlItem, SegmentedLink, SegmentedLinks };
