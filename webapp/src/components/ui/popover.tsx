/**
 * ⚠️ Diverges from the shadcn registry. Preserve these when re-vendoring with `vp exec shadcn add popover`:
 * 1. Fixed positioning keeps panels aligned inside drawers (`overlay-reflow.stories.tsx`).
 * 2. TipPopover's fade option uses an opacity fade without zoom.
 * 3. The default scales from the trigger with no slide, and a keyboard open is instant (`webapp/DESIGN.md` § Motion).
 */
import { Popover as PopoverPrimitive } from "@base-ui/react/popover";
import type * as React from "react";

import { cn } from "cn";

function Popover({ ...props }: PopoverPrimitive.Root.Props) {
	return <PopoverPrimitive.Root data-slot="popover" {...props} />;
}

function PopoverTrigger({ ...props }: PopoverPrimitive.Trigger.Props) {
	return <PopoverPrimitive.Trigger data-slot="popover-trigger" {...props} />;
}

/**
 * How a panel enters, in 150 ms. `default`: a fade and a scale from the trigger. `fade`: a fade with no
 * zoom, for a tip a reader moves across quickly (`TipPopover`); none where the reader asks for less motion.
 */
const POPOVER_MOTION = {
	default:
		"data-open:animate-in data-open:fade-in-0 motion-safe:zoom-in-95 data-closed:animate-out data-closed:fade-out-0 motion-safe:zoom-out-95 data-instant:animate-none",
	fade: "transition-opacity ease-out data-ending-style:opacity-0 data-starting-style:opacity-0 motion-reduce:transition-none",
} as const;

function PopoverContent({
	className,
	motion = "default",
	align = "center",
	alignOffset = 0,
	side = "bottom",
	sideOffset = 4,
	...props
}: PopoverPrimitive.Popup.Props &
	Pick<PopoverPrimitive.Positioner.Props, "align" | "alignOffset" | "side" | "sideOffset"> & {
		motion?: keyof typeof POPOVER_MOTION;
	}) {
	return (
		<PopoverPrimitive.Portal>
			{/* Viewport-relative, not `absolute` — see `overlay-reflow.stories.tsx`. */}
			<PopoverPrimitive.Positioner
				align={align}
				alignOffset={alignOffset}
				positionMethod="fixed"
				side={side}
				sideOffset={sideOffset}
				className="isolate z-50"
			>
				<PopoverPrimitive.Popup
					data-slot="popover-content"
					className={cn(
						"z-50 flex w-72 origin-(--transform-origin) flex-col gap-2.5 rounded-lg bg-popover p-2.5 text-sm text-popover-foreground shadow-md ring-1 ring-foreground/10 outline-hidden duration-150",
						POPOVER_MOTION[motion],
						className,
					)}
					{...props}
				/>
			</PopoverPrimitive.Positioner>
		</PopoverPrimitive.Portal>
	);
}

function PopoverHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="popover-header"
			className={cn("flex flex-col gap-0.5 text-sm", className)}
			{...props}
		/>
	);
}

function PopoverTitle({ className, ...props }: PopoverPrimitive.Title.Props) {
	return (
		<PopoverPrimitive.Title
			data-slot="popover-title"
			className={cn("font-medium", className)}
			{...props}
		/>
	);
}

function PopoverDescription({ className, ...props }: PopoverPrimitive.Description.Props) {
	return (
		<PopoverPrimitive.Description
			data-slot="popover-description"
			className={cn("text-muted-foreground", className)}
			{...props}
		/>
	);
}

export { Popover, PopoverContent, PopoverDescription, PopoverHeader, PopoverTitle, PopoverTrigger };
