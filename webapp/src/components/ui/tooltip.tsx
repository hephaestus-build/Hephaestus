import {
	TooltipArrow,
	TooltipContent as TooltipContentPrimitive,
	Tooltip as TooltipPrimitive,
	TooltipShortcut as TooltipShortcutPrimitive,
	TooltipTrigger as TooltipTriggerPrimitive,
} from "@ui-sdk/react/tooltip";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { Kbd } from "@/components/ui/kbd";
import { POPUP_MOTION } from "@/components/ui/popup-motion";

/* UI SDK groups tooltips without a provider. The first waits 600 ms, then the next opens at once with data-instant (DESIGN.md, Motion). */
/**
 * **Use it** for a short hint on hover or focus, or use `type="label"` to name an icon button from the first render.
 * **Not for** links or actions. Use Popover for interactive content and visible text for essential instructions.
 *
 * Do: describe what a control does in a few words.
 * Don't: put a link in a hint that disappears as focus moves.
 *
 * For an action with a shortcut, set `shortcut="mod+b"` here and put TooltipShortcut after the text.
 * The trigger then announces the keys. Register the shortcut on the page that owns the action.
 *
 * [APG tooltip](https://www.w3.org/WAI/ARIA/apg/patterns/tooltip/) · [UI SDK](https://ui-sdk.dev/docs/react/components/tooltip)
 */
function Tooltip(props: ComponentProps<typeof TooltipPrimitive>) {
	return <TooltipPrimitive {...props} />;
}

/** Connects the hint to the control that receives focus or pointer input. */
function TooltipTrigger(props: ComponentProps<typeof TooltipTriggerPrimitive>) {
	return <TooltipTriggerPrimitive {...props} />;
}

/** The hint and arrow can sit inside a sentence, such as a relative date in a paragraph. */
function TooltipContent({
	className,
	side = "top",
	sideOffset = 6,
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
			render={<span />}
			align={align}
			alignOffset={alignOffset}
			side={side}
			sideOffset={sideOffset}
			className={cn(
				"z-50 w-fit max-w-[min(var(--container-xs),var(--available-width))] origin-(--transform-origin) rounded-md bg-foreground px-2.5 py-1.5 text-xs text-pretty wrap-anywhere text-background",
				POPUP_MOTION,
				className,
			)}
			{...props}
		>
			{children}
			<TooltipArrow
				render={<span />}
				className="z-50 size-2.5 translate-y-[calc(-50%_-_2px)] rotate-45 rounded-xs bg-foreground fill-foreground data-[side=bottom]:top-1 data-[side=left]:top-1/2! data-[side=left]:-right-1 data-[side=left]:-translate-y-1/2 data-[side=right]:top-1/2! data-[side=right]:-left-1 data-[side=right]:-translate-y-1/2 data-[side=top]:-bottom-2.5"
			/>
		</TooltipContentPrimitive>
	);
}

/** The shortcut from Tooltip as a key cap for the reader's platform, such as `⌘B` or `Ctrl+B`. */
function TooltipShortcut({
	className,
	...props
}: Omit<ComponentProps<typeof TooltipShortcutPrimitive>, "className" | "render"> & {
	className?: string;
}) {
	return (
		<TooltipShortcutPrimitive
			className={cn("ms-2 -me-1", className)}
			render={({ children, ...shortcut }) => <Kbd {...shortcut}>{children}</Kbd>}
			{...props}
		/>
	);
}

export { Tooltip, TooltipContent, TooltipShortcut, TooltipTrigger };
