import {
	HoverCardContent as HoverCardContentPrimitive,
	HoverCard as HoverCardPrimitive,
	HoverCardTrigger as HoverCardTriggerPrimitive,
} from "@ui-sdk/react/hover-card";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { POPUP_MOTION } from "@/components/ui/popup-motion";

/**
 * **Use it** to preview a link destination on hover or keyboard focus.
 * **Not for** a required step. Use Popover for actions or Tooltip for a short hint.
 *
 * Do: keep the destination usable without the preview, including on touch screens.
 * Don't: put information in the card that the destination omits.
 *
 * Disabling the preview leaves the link active. Its content supplies any loading, empty or error message.
 *
 * [APG link](https://www.w3.org/WAI/ARIA/apg/patterns/link/) · [UI SDK](https://ui-sdk.dev/docs/react/components/hover-card)
 */
function HoverCard(props: ComponentProps<typeof HoverCardPrimitive>) {
	return <HoverCardPrimitive {...props} />;
}

/** Keeps the link destination and opens its preview. */
function HoverCardTrigger(props: ComponentProps<typeof HoverCardTriggerPrimitive>) {
	return <HoverCardTriggerPrimitive {...props} />;
}

/** Positions the preview beside its link. */
function HoverCardContent({
	className,
	side = "bottom",
	sideOffset = 4,
	align = "center",
	alignOffset = 4,
	...props
}: Omit<ComponentProps<typeof HoverCardContentPrimitive>, "className"> & { className?: string }) {
	return (
		<HoverCardContentPrimitive
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			className={cn(
				"z-50 w-64 max-w-(--available-width) origin-(--transform-origin) rounded-lg bg-popover p-2.5 text-sm wrap-anywhere text-popover-foreground shadow-lg ring-1 ring-foreground/10 outline-hidden",
				POPUP_MOTION,
				className,
			)}
			{...props}
		/>
	);
}

export { HoverCard, HoverCardContent, HoverCardTrigger };
