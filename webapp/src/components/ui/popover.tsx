/**
 * ⚠️ Diverges from the shadcn registry. Preserve these when re-vendoring with `vp exec shadcn add popover`:
 * 1. TipPopover's fade option uses an opacity fade without zoom.
 * 2. The default scales from the trigger with no slide (`webapp/DESIGN.md` § Motion).
 */
import {
	PopoverContent as PopoverContentPrimitive,
	PopoverDescription as PopoverDescriptionPrimitive,
	Popover as PopoverPrimitive,
	PopoverTitle as PopoverTitlePrimitive,
	PopoverTrigger as PopoverTriggerPrimitive,
} from "@ui-sdk/react/popover";
import type * as React from "react";

import { cn } from "cn";
import { PopupScope, usePopupContainer } from "@/components/ui/popup-container";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

function Popover(props: React.ComponentProps<typeof PopoverPrimitive>) {
	return <PopoverPrimitive container={usePopupContainer()} {...props} />;
}

function PopoverTrigger(props: React.ComponentProps<typeof PopoverTriggerPrimitive>) {
	return <PopoverTriggerPrimitive {...props} />;
}

/**
 * How a panel enters, in 150 ms. `default`: a fade and a scale from the trigger. `fade`: a fade with no
 * zoom, for a tip a reader moves across quickly (`TipPopover`); none where the reader asks for less motion.
 */
const POPOVER_MOTION = {
	default:
		"data-open:animate-in data-open:fade-in-0 motion-safe:zoom-in-95 data-closed:animate-out data-closed:fade-out-0 motion-safe:zoom-out-95",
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
}: Styled<React.ComponentProps<typeof PopoverContentPrimitive>> & {
	motion?: keyof typeof POPOVER_MOTION;
}) {
	return (
		<PopoverContentPrimitive
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			className={cn(
				"z-50 flex w-72 origin-(--transform-origin) flex-col gap-2.5 rounded-lg bg-popover p-2.5 text-sm text-popover-foreground shadow-md ring-1 ring-foreground/10 outline-hidden duration-150",
				POPOVER_MOTION[motion],
				className,
			)}
			{...props}
		/>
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

function PopoverTitle({
	className,
	...props
}: Styled<React.ComponentProps<typeof PopoverTitlePrimitive>>) {
	return <PopoverTitlePrimitive className={cn("font-medium", className)} {...props} />;
}

function PopoverDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof PopoverDescriptionPrimitive>>) {
	return (
		<PopoverDescriptionPrimitive className={cn("text-muted-foreground", className)} {...props} />
	);
}

export { Popover, PopoverContent, PopoverDescription, PopoverHeader, PopoverTitle, PopoverTrigger };
