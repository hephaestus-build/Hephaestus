import {
	ResizableHandle as ResizableHandlePrimitive,
	ResizablePanel as ResizablePanelPrimitive,
	Resizable as ResizablePrimitive,
} from "@ui-sdk/react/resizable";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";

import { cn } from "cn";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { partClass } from "@/components/ui/part-class";

const resizableVariants = cva("size-full min-h-0 min-w-0", {
	variants: {
		variant: {
			default: "",
			outlined: "overflow-hidden rounded-xl border bg-card text-card-foreground",
		},
	},
	defaultVariants: { variant: "default" },
});

/**
 * Panels that share a row or a column, with a divider that a person moves.
 *
 * **Use it** when the best split depends on the person's task, such as a file list beside a file.
 * **Not for** content that one layout suits. Use a grid. For a panel that opens over the page, use `Sheet` or `Drawer`.
 *
 * Give the group a height, and each panel a `minSize` that keeps its content readable.
 * On a narrow screen, set `orientation` to `vertical`: two columns do not fit in 320 px.
 *
 * Offer a second way to set the size, such as buttons that use `createResizableController`. Some people cannot drag, and a phone has no arrow keys.
 * `onLayoutChange` runs on each step of a drag. Save in `onLayoutCommit`, or pass `autoSaveId` to keep the layout in this browser.
 *
 * Do: name the handle for the panel before it, such as "Resize files". Don't: hide the only copy of an action in a panel that collapses.
 *
 * [APG window splitter](https://www.w3.org/WAI/ARIA/apg/patterns/windowsplitter/) · [UI SDK](https://ui-sdk.dev/docs/react/components/resizable)
 */
function Resizable({
	className,
	variant,
	...props
}: Omit<ComponentProps<typeof ResizablePrimitive>, "className"> &
	VariantProps<typeof resizableVariants> & { className?: string }) {
	return (
		<ResizablePrimitive className={cn(resizableVariants({ variant }), className)} {...props} />
	);
}

/** One area of the group. It scrolls when its content does not fit. A size is a percentage, or a string with `px` or `rem`. */
function ResizablePanel({ className, ...props }: ComponentProps<typeof ResizablePanelPrimitive>) {
	return (
		<ResizablePanelPrimitive
			className={partClass("overflow-auto data-collapsed:overflow-hidden", className)}
			{...props}
		/>
	);
}

/**
 * The divider between two panels. Arrow keys move it, Home and End go to its limits, and Enter collapses a `collapsible` panel.
 * A double-click returns it to its first position. A disabled handle is a plain line.
 */
function ResizableHandle({
	className,
	...props
}: Omit<
	ComponentProps<typeof ResizableHandlePrimitive>,
	"className" | "children" | "aria-label" | "aria-labelledby"
> &
	AccessibleNameProps & { className?: string }) {
	return (
		<ResizableHandlePrimitive
			className={cn(
				"group/resizable-handle relative z-10 flex items-center justify-center bg-border transition-colors duration-150 focus-visible:bg-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring data-dragging:bg-ring data-hovering:bg-ring data-horizontal:w-px data-vertical:h-px",
				className,
			)}
			{...props}
		>
			<span
				aria-hidden
				className="shrink-0 rounded-full bg-control-edge transition-colors duration-150 group-focus-visible/resizable-handle:bg-ring group-data-dragging/resizable-handle:bg-ring group-data-hovering/resizable-handle:bg-ring group-data-disabled/resizable-handle:hidden group-data-horizontal/resizable-handle:h-6 group-data-horizontal/resizable-handle:w-1 group-data-vertical/resizable-handle:h-1 group-data-vertical/resizable-handle:w-6"
			/>
		</ResizableHandlePrimitive>
	);
}

export { createResizableController } from "@ui-sdk/react/resizable";
export { Resizable, ResizableHandle, ResizablePanel };
