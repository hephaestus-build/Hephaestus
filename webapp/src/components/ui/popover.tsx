import {
	PopoverContent as PopoverContentPrimitive,
	PopoverDescription as PopoverDescriptionPrimitive,
	Popover as PopoverPrimitive,
	PopoverTitle as PopoverTitlePrimitive,
	PopoverTrigger as PopoverTriggerPrimitive,
} from "@ui-sdk/react/popover";
import type * as React from "react";

import { cn } from "cn";
import {
	InstantProvider,
	POPUP_MOTION,
	useInstant,
	useInstantOpenChange,
} from "@/components/ui/popup-motion";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

function Popover({
	onOpenChange,
	onOpenChangeComplete,
	...props
}: React.ComponentProps<typeof PopoverPrimitive>) {
	const motion = useInstantOpenChange(onOpenChange, onOpenChangeComplete);
	return (
		<InstantProvider instant={motion.instant}>
			<PopoverPrimitive
				onOpenChange={motion.onOpenChange}
				onOpenChangeComplete={motion.onOpenChangeComplete}
				{...props}
			/>
		</InstantProvider>
	);
}

function PopoverTrigger(props: React.ComponentProps<typeof PopoverTriggerPrimitive>) {
	return <PopoverTriggerPrimitive {...props} />;
}

/** `fade`: no scale, for a tip a reader moves across quickly (`TipPopover`). */
const POPOVER_MOTION = {
	default: POPUP_MOTION,
	fade: "transition-opacity duration-150 ease-out data-ending-style:opacity-0 data-starting-style:opacity-0 data-instant:transition-none",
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
			data-instant={useInstant() ? "" : undefined}
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			className={cn(
				"z-50 flex w-72 origin-(--transform-origin) flex-col gap-2.5 rounded-lg bg-popover p-2.5 text-sm text-popover-foreground shadow-md ring-1 ring-foreground/10 outline-hidden",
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

export { PopoverClose } from "@ui-sdk/react/popover";
export { Popover, PopoverContent, PopoverDescription, PopoverHeader, PopoverTitle, PopoverTrigger };
