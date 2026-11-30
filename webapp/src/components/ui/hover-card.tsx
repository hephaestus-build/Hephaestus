import {
	HoverCardContent as HoverCardContentPrimitive,
	HoverCard as HoverCardPrimitive,
	HoverCardTrigger as HoverCardTriggerPrimitive,
} from "@ui-sdk/react/hover-card";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { PopupScope, usePopupContainer } from "@/components/ui/popup-container";

function HoverCard(props: ComponentProps<typeof HoverCardPrimitive>) {
	return <HoverCardPrimitive container={usePopupContainer()} {...props} />;
}

function HoverCardTrigger(props: ComponentProps<typeof HoverCardTriggerPrimitive>) {
	return <HoverCardTriggerPrimitive {...props} />;
}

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
				"z-50 w-64 origin-(--transform-origin) rounded-lg bg-popover p-2.5 text-sm text-popover-foreground shadow-md ring-1 ring-foreground/10 outline-hidden duration-150 motion-safe:zoom-in-95 motion-safe:zoom-out-95 data-open:animate-in data-open:fade-in-0 data-closed:animate-out data-closed:fade-out-0",
				className,
			)}
			{...props}
		/>
	);
}

export { HoverCard, HoverCardContent, HoverCardTrigger };
