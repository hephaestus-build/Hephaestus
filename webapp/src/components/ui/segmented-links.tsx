import type { ComponentProps } from "react";

import { cn } from "cn";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { partClass } from "@/components/ui/part-class";

// SegmentedControl takes its look from here, not the reverse: the page header shows links on every
// page, and an import of SegmentedControl would load its radio code with each of them.
const SEGMENT_TRACK =
	"relative inline-flex min-h-8 w-fit max-w-full items-stretch gap-0.5 rounded-lg bg-muted p-0.5";
const SEGMENT =
	"relative inline-flex min-h-7 min-w-0 items-center justify-center gap-1 rounded-md px-2.5 py-1 text-center text-sm wrap-anywhere font-medium text-muted-foreground outline-none transition-colors hover:text-foreground focus-visible:outline-1 focus-visible:outline-ring focus-visible:ring-3 focus-visible:ring-focus-halo [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4";

/**
 * The look of SegmentedControl for two to five views that each have an address, such as a grouping
 * in the search of the page. Each choice is a link, so a reader can open it in a new tab or copy it.
 *
 * It is a navigation landmark: name it with `aria-label` or `aria-labelledby`, and give it the
 * `currentId` of the view that the page shows. Where the choice has no address, use SegmentedControl.
 */
function SegmentedLinks({ className, ...props }: ComponentProps<typeof CurrentList>) {
	return (
		<CurrentList
			kind="page"
			render={<nav />}
			className={partClass(SEGMENT_TRACK, className)}
			{...props}
		/>
	);
}

/** One view. Pass a link without content as `render`, such as a router link, and a unique `itemId`. */
function SegmentedLink({ className, ...props }: ComponentProps<typeof CurrentListItem>) {
	return (
		<CurrentListItem
			className={partClass(
				cn(
					SEGMENT,
					"data-current:bg-background data-current:text-foreground data-current:shadow-sm data-current:ring-1 data-current:ring-foreground/10 dark:data-current:bg-input/50 forced-colors:data-current:border-2",
				),
				className,
			)}
			{...props}
		/>
	);
}

export { SEGMENT, SEGMENT_TRACK, SegmentedLink, SegmentedLinks };
