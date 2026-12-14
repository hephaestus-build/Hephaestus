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

function ScrollArea({
	className,
	viewportClassName,
	children,
	viewportRef,
	...props
}: Omit<ComponentProps<typeof ScrollAreaPrimitive>, "className"> & {
	className?: string;
	/** Ref to the scrolling Viewport (the element that actually overflows) — needed for scroll-position
	 * logic like auto-scroll/scroll-to-bottom. A ref on Root would never observe scroll events. */
	viewportRef?: Ref<HTMLDivElement>;
	/**
	 * Classes for the Viewport — the element that actually overflows. This is where a bounding height
	 * belongs: the Viewport defaults to `size-full` (height: 100%), which only resolves against an
	 * ancestor with a *definite* height, so a `max-h-*` on the Root (or a `max-h` flex column around it)
	 * never clips and the content renders full-height. A `max-h-*` here caps the Viewport's own box, so
	 * it grows to content and then scrolls — no fixed-height ancestor required.
	 */
	viewportClassName?: string;
}) {
	return (
		<ScrollAreaPrimitive className={cn("relative", className)} {...props}>
			<ScrollAreaViewport
				ref={viewportRef}
				// ⚠️ Diverges from the shadcn registry: no `outline-none`, and `focus-visible:outline-ring`.
				// Upstream's `outline-none` sets the outline style to `none`, which voids its own
				// `focus-visible:outline-1`, so the half-transparent ring was the only sign of focus.
				className={cn(
					"size-full rounded-[inherit] transition-[color,box-shadow] focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
					viewportClassName,
				)}
			>
				<ScrollAreaContent>{children}</ScrollAreaContent>
			</ScrollAreaViewport>
			<ScrollBar />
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
				"flex p-px transition-colors data-horizontal:h-2.5 data-horizontal:flex-col data-horizontal:border-t data-horizontal:border-t-transparent data-vertical:w-2.5 data-vertical:border-l data-vertical:border-l-transparent",
				className,
			)}
			{...props}
		>
			<ScrollAreaThumb className="relative flex-1 rounded-full bg-border" />
		</ScrollAreaScrollbar>
	);
}

export { ScrollArea, ScrollBar };
