import {
	TooltipArrow,
	TooltipContent as TooltipContentPrimitive,
	Tooltip as TooltipPrimitive,
	TooltipTrigger as TooltipTriggerPrimitive,
} from "@ui-sdk/react/tooltip";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { usePopupContainer } from "@/components/ui/popup-container";

/**
 * ⚠️ Diverges from the shadcn registry, whose provider sets `delay={0}` and whose `Tooltip` wraps
 * itself in one. UI SDK groups every tooltip without a provider: the first one waits 600 ms, and an
 * adjacent one opens at once with `data-instant` and no animation (`webapp/DESIGN.md` § Motion).
 */
function Tooltip(props: ComponentProps<typeof TooltipPrimitive>) {
	return <TooltipPrimitive container={usePopupContainer()} {...props} />;
}

function TooltipTrigger(props: ComponentProps<typeof TooltipTriggerPrimitive>) {
	return <TooltipTriggerPrimitive {...props} />;
}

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
				"z-50 w-fit max-w-xs origin-(--transform-origin) rounded-md bg-foreground px-3 py-1.5 text-xs text-background duration-150 data-instant:animate-none motion-safe:zoom-in-95 motion-safe:zoom-out-95 data-open:animate-in data-open:fade-in-0 data-closed:animate-out data-closed:fade-out-0",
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
