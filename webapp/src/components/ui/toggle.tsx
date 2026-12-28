import { Toggle as TogglePrimitive } from "@ui-sdk/react/toggle";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";

// Keep selection visible on hover. The border and weight mark the choice and the ring marks focus.
const TOGGLE_BASE =
	"inline-flex items-center justify-center gap-1 rounded-md border border-transparent bg-clip-padding text-sm font-medium wrap-anywhere whitespace-normal transition-colors hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring disabled:pointer-events-none disabled:opacity-50 aria-invalid:border-destructive data-pressed:z-10 data-pressed:border-primary data-pressed:bg-highlight-wash data-pressed:hover:bg-highlight-wash data-pressed:font-semibold data-pressed:text-foreground [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4";

const toggleVariants = cva(
	"group/toggle aria-disabled:pointer-events-none aria-disabled:opacity-50",
	{
		variants: {
			variant: {
				default: `${TOGGLE_BASE} bg-transparent`,
				outline: `${TOGGLE_BASE} border-button-outline-edge bg-button-outline shadow-xs active:shadow-none`,
				chip: `${TOGGLE_BASE} rounded-full p-0 data-pressed:ring-2 data-pressed:ring-primary data-pressed:ring-offset-1`,
				filled: `${TOGGLE_BASE} p-0 text-muted-foreground data-pressed:bg-primary data-pressed:text-primary-foreground data-pressed:hover:bg-primary data-pressed:hover:text-primary-foreground`,
				action: buttonVariants({ variant: "action", size: null }),
				chart: `${TOGGLE_BASE} items-end gap-0 rounded px-px py-1`,
				button: buttonVariants({ variant: "outline", size: null }),
				quiet: buttonVariants({ variant: "quiet", size: null }),
			},
			pressedTone: {
				success:
					"data-pressed:border-success/40 data-pressed:bg-success-pressed data-pressed:text-success data-pressed:hover:bg-success-pressed-hover data-pressed:hover:text-success",
				destructive:
					"data-pressed:border-destructive/40 data-pressed:bg-destructive-pressed data-pressed:text-destructive data-pressed:hover:bg-destructive-pressed-hover data-pressed:hover:text-destructive",
				neutral:
					"data-pressed:border-foreground/25 data-pressed:bg-muted data-pressed:text-foreground data-pressed:hover:bg-muted data-pressed:hover:text-foreground",
			},
			size: {
				default: "min-h-9 min-w-9 px-2.5",
				sm: "min-h-7 min-w-7 rounded-[min(var(--radius-md),12px)] px-1.5 text-xs",
				lg: "min-h-10 min-w-10 px-3",
				icon: "size-9",
				"icon-sm": "size-7 rounded-[min(var(--radius-md),12px)]",
				chart: "min-w-3 flex-1",
			},
		},
		compoundVariants: [
			{ variant: "button", size: "default", className: "gap-1.5 px-2.5" },
			{
				pressedTone: ["success", "destructive", "neutral"],
				className: "data-pressed:focus-visible:border-ring data-pressed:focus-visible:ring-ring",
			},
		],
		defaultVariants: {
			variant: "default",
			size: "default",
		},
	},
);

/**
 * **Use it** for one reversible choice such as Bookmark. Keep the name stable in both states.
 * **Not for** a command such as Save. Use Button.
 *
 * Use `defaultPressed` for an initial choice or `pressed` and `onPressedChange` to control it.
 * Selection uses a warm fill, a border and heavier text on the default and outline variants.
 * A quiet toggle changes its background. Group related choices with ToggleGroup.
 *
 * [APG toggle button](https://www.w3.org/WAI/ARIA/apg/patterns/button/) · [UI SDK](https://ui-sdk.dev/docs/react/components/toggle)
 */
function Toggle({
	className,
	variant = "default",
	size = "default",
	tabIndex = 0,
	...props
}: Omit<ComponentProps<typeof TogglePrimitive>, "className"> &
	Pick<VariantProps<typeof toggleVariants>, "variant" | "size"> & { className?: string }) {
	return (
		<TogglePrimitive
			className={cn(toggleVariants({ variant, size, className }))}
			tabIndex={tabIndex}
			{...props}
		/>
	);
}

export { Toggle, toggleVariants };
