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

/**
 * **Use it** for a short explanation or action next to the control that opens it.
 * **Not for** a plain hint on focus. Use Tooltip for a hint or Dialog for a focused task.
 *
 * The content supplies any empty, loading or error message.
 * Set `focusableWhenDisabled` on a disabled trigger to keep it in the tab order.
 * PopoverClose dismisses the popup and restores focus to its trigger.
 *
 * Do: give the popup a title and an action that closes it.
 * Don't: put a long workflow in a panel that closes when focus leaves.
 *
 * [ARIA dialog role](https://www.w3.org/TR/wai-aria-1.2/#dialog) · [APG for modal popovers](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/) · [UI SDK](https://ui-sdk.dev/docs/react/components/popover)
 */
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

/** Opens the popup and anchors its position. */
function PopoverTrigger(props: React.ComponentProps<typeof PopoverTriggerPrimitive>) {
	return <PopoverTriggerPrimitive {...props} />;
}

/** `fade`: no scale, for a tip a reader moves across quickly (`TipPopover`). */
const POPOVER_MOTION = {
	default: POPUP_MOTION,
	fade: "transition-opacity duration-150 ease-out data-ending-style:duration-100 data-ending-style:ease-exit data-ending-style:opacity-0 data-starting-style:opacity-0 data-instant:transition-none",
} as const;

/** Positions the dialog beside the trigger or presents it as a sheet. */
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
				"z-50 flex w-72 max-w-(--available-width) origin-(--transform-origin) flex-col gap-3 rounded-xl bg-popover p-4 text-sm wrap-anywhere text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-hidden",
				POPOVER_MOTION[motion],
				// UI SDK drives the sheet's swipe and spring. A second scale leaves gaps at its edges.
				"data-[presentation=sheet]:mx-auto data-[presentation=sheet]:w-full data-[presentation=sheet]:max-w-2xl data-[presentation=sheet]:scale-100 data-[presentation=sheet]:rounded-b-none data-[presentation=sheet]:transition-none",
				className,
			)}
			{...props}
		/>
	);
}

/** Groups the title with the supporting explanation. */
function PopoverHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="popover-header"
			className={cn("flex flex-col gap-1 text-sm", className)}
			{...props}
		/>
	);
}

/** Names the popup for readers and screen readers. */
function PopoverTitle({
	className,
	...props
}: Styled<React.ComponentProps<typeof PopoverTitlePrimitive>>) {
	return <PopoverTitlePrimitive className={cn("font-semibold", className)} {...props} />;
}

/** Adds context to the popup title. */
function PopoverDescription({
	className,
	...props
}: Styled<React.ComponentProps<typeof PopoverDescriptionPrimitive>>) {
	return (
		<PopoverDescriptionPrimitive
			className={cn("leading-relaxed text-muted-foreground", className)}
			{...props}
		/>
	);
}

export { PopoverClose } from "@ui-sdk/react/popover";
export { Popover, PopoverContent, PopoverDescription, PopoverHeader, PopoverTitle, PopoverTrigger };
