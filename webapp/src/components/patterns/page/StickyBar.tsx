import { mergeProps, renderElement } from "@ui-sdk/react/primitive";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";

/**
 * **Use it** for a control that stays at the top of a page while the page scrolls under it.
 * **Not for** the header of a dialog, drawer or sheet. Their bodies fade by themselves.
 *
 * The ground is solid behind the control and fades out below it, so no line of text is cut through.
 * Give the targets and the focusable controls below it `scroll-mt-20` or more: then a link and the
 * Tab key bring them out from under the bar.
 * Use `render={<nav aria-label="…" />}` for navigation.
 */
export function StickyBar({ className, render, ...props }: ElementProps<"div">) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "sticky-bar",
				className: cn(
					"sticky top-0 z-10 min-w-0 bg-background ps-(--navigation-button-inset,0px) pt-2",
					"after:pointer-events-none after:absolute after:inset-x-0 after:top-full after:h-7 after:bg-linear-to-b after:from-background after:via-background/80 after:via-45% after:to-transparent forced-colors:after:hidden",
					className,
				),
			},
			props,
		),
		render,
	);
}
