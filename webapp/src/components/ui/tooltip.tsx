import {
	TooltipArrow,
	TooltipContent as TooltipContentPrimitive,
	Tooltip as TooltipPrimitive,
	TooltipTrigger as TooltipTriggerPrimitive,
} from "@ui-sdk/react/tooltip";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { POPUP_MOTION } from "@/components/ui/popup-motion";

/* UI SDK groups tooltips without a provider. The first waits 600 ms, then the next opens at once with data-instant (DESIGN.md, Motion). */
/**
 * **Use it** for a short hint on hover or focus, or use `type="label"` to name an icon button from the first render.
 * **Not for** links or actions. Use Popover for interactive content and visible text for essential instructions.
 *
 * Do: describe what a control does in a few words.
 * Don't: put a link in a hint that disappears as focus moves.
 *
 * [APG tooltip](https://www.w3.org/WAI/ARIA/apg/patterns/tooltip/) · [UI SDK](https://ui-sdk.dev/docs/components/tooltip)
 */
function Tooltip(props: ComponentProps<typeof TooltipPrimitive>) {
	return <TooltipPrimitive {...props} />;
}

/** Connects the hint to the control that receives focus or pointer input. */
function TooltipTrigger(props: ComponentProps<typeof TooltipTriggerPrimitive>) {
	return <TooltipTriggerPrimitive {...props} />;
}

/** Positions the hint and its arrow beside the trigger. */
function TooltipContent({
	className,
	side = "top",
	sideOffset = 4,
	align = "center",
	alignOffset = 0,
	children,
	...props
}: Omit<ComponentProps<typeof TooltipContentPrimitive>, "className" | "children"> & {
	className?: string;
	children?: ReactNode;
}) {
	return (
		<TooltipContentPrimitive
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			className={cn(
				"z-50 w-fit max-w-xs origin-(--transform-origin) rounded-md bg-foreground px-3 py-1.5 text-xs text-background",
				POPUP_MOTION,
				className,
			)}
			{...props}
		>
			{children}
			<TooltipArrow className="z-50 size-2.5 translate-y-[calc(-50%_-_2px)] rotate-45 rounded-xs bg-foreground fill-foreground data-[side=bottom]:top-1 data-[side=left]:top-1/2! data-[side=left]:-right-1 data-[side=left]:-translate-y-1/2 data-[side=right]:top-1/2! data-[side=right]:-left-1 data-[side=right]:-translate-y-1/2 data-[side=top]:-bottom-2.5" />
		</TooltipContentPrimitive>
	);
}

export { Tooltip, TooltipContent, TooltipTrigger };
