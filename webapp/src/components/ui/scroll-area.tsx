import {
	ScrollAreaContent,
	ScrollAreaCorner,
	ScrollArea as ScrollAreaPrimitive,
	ScrollAreaScrollbar,
	ScrollAreaThumb,
	ScrollAreaViewport,
} from "@ui-sdk/react/scroll-area";
import type { ComponentProps, Ref } from "react";

import { cn } from "cn";

const SCROLL_VIEWPORT =
	"size-full min-w-0 scroll-p-1 rounded-[inherit] [--scroll-fade-size:1rem] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-[at-end]:[--scroll-fade-b-size:0px] data-[at-start]:[--scroll-fade-t-size:0px] data-[overflow-y]:not-focus-within:scroll-fade-y";

/**
 * **Use it** to keep a log or list inside a bounded region.
 * **Not for** splitting a result set into pages. Use Pagination.
 *
 * Give the root a fixed height or put a maximum height on the viewport.
 * Leave room for the scrollbar at the end of a line. Use `type="auto"` to show the thumb whenever content overflows.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/scroll-area)
 */
function ScrollArea({
	className,
	viewportClassName,
	children,
	viewportRef,
	...props
}: Omit<ComponentProps<typeof ScrollAreaPrimitive>, "className"> & {
	className?: string;
	/** The element that receives native scroll events. */
	viewportRef?: Ref<HTMLDivElement>;
	/** Use `max-h-*` here when the content should grow until it reaches a limit. */
	viewportClassName?: string;
}) {
	return (
		<ScrollAreaPrimitive className={cn("relative min-w-0", className)} {...props}>
			<ScrollAreaViewport ref={viewportRef} className={cn(SCROLL_VIEWPORT, viewportClassName)}>
				<ScrollAreaContent>{children}</ScrollAreaContent>
			</ScrollAreaViewport>
			<ScrollBar />
			<ScrollBar orientation="horizontal" />
			<ScrollAreaCorner />
		</ScrollAreaPrimitive>
	);
}

/** UI SDK positions the bar along its edge, so it takes only its thickness here. */
function ScrollBar({
	className,
	orientation = "vertical",
	...props
}: Omit<ComponentProps<typeof ScrollAreaScrollbar>, "className"> & { className?: string }) {
	return (
		<ScrollAreaScrollbar
			orientation={orientation}
			className={cn(
				"flex p-0.5 opacity-0 transition-opacity duration-150 ease-out data-visible:opacity-100 data-visible:duration-100 motion-reduce:transition-none data-horizontal:h-2.5 data-horizontal:flex-col data-vertical:w-2.5",
				className,
			)}
			{...props}
		>
			<ScrollAreaThumb className="relative flex-1 rounded-full bg-control-edge transition-colors hover:bg-muted-foreground data-dragging:bg-muted-foreground" />
		</ScrollAreaScrollbar>
	);
}

export { SCROLL_VIEWPORT, ScrollArea, ScrollBar };
