import { Toggle as TogglePrimitive } from "@ui-sdk/react/toggle";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";

import { cn } from "cn";

/**
 * ⚠️ Diverges from the shadcn registry — `shadcn add toggle` drops the following; re-apply them.
 *
 * 1. One state, one channel, so no two of them can look alike: hover owns the background, selection
 *    owns the border colour and the type weight, focus-visible owns the ring and the outline,
 *    disabled owns the opacity. The outline is the 1 px ring-coloured line that upstream draws with
 *    the border. Without it, the half-transparent ring is the only sign of focus, and it does not
 *    reach 3:1 against the ground (WCAG 2.2 SC 1.4.11). Selection never moves onto a muted-family
 *    `bg-*` — `--muted`, `--accent` and `--secondary` are the same colour in this theme, so a pressed
 *    background is a hovered background.
 *    The weight carries selection without colour, which WCAG 2.2 SC 1.4.1 requires of a state a hue
 *    would otherwise be the only sign of. `aria-disabled` as well as `disabled`: a standalone toggle
 *    carries only the native attribute, one inside a group carries both.
 * 2. `chip` and `filled`, two icon-only picker cells where a fill or ring cannot be mistaken for
 *    hover as it would on a label: `chip` is round, unpadded and rings when chosen; `filled` takes
 *    the primary fill when chosen.
 * 3. `tabIndex={0}`, which a caller can override, for the reason in `button.tsx`. In a group, the
 *    group's roving tab stop decides it.
 */
const toggleVariants = cva(
	"group/toggle inline-flex items-center justify-center gap-1 rounded-lg border border-transparent bg-clip-padding text-sm font-medium whitespace-nowrap transition-all hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-1 focus-visible:outline-ring disabled:pointer-events-none disabled:opacity-50 aria-disabled:pointer-events-none aria-disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-destructive/20 aria-pressed:z-10 aria-pressed:border-primary aria-pressed:font-semibold aria-pressed:text-foreground dark:aria-invalid:ring-destructive/40 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
	{
		variants: {
			variant: {
				default: "bg-transparent",
				outline: "border-input bg-transparent",
				chip: "rounded-full p-0 aria-pressed:ring-2 aria-pressed:ring-primary aria-pressed:ring-offset-1",
				filled:
					"p-0 text-muted-foreground aria-pressed:bg-primary aria-pressed:text-primary-foreground aria-pressed:hover:bg-primary aria-pressed:hover:text-primary-foreground",
			},
			size: {
				default: "h-8 min-w-8 px-2",
				sm: "h-7 min-w-7 rounded-[min(var(--radius-md),12px)] px-1.5 text-xs",
				lg: "h-9 min-w-9 px-2.5",
			},
		},
		defaultVariants: {
			variant: "default",
			size: "default",
		},
	},
);

function Toggle({
	className,
	variant = "default",
	size = "default",
	tabIndex = 0,
	...props
}: Omit<ComponentProps<typeof TogglePrimitive>, "className"> &
	VariantProps<typeof toggleVariants> & { className?: string }) {
	return (
		<TogglePrimitive
			className={cn(toggleVariants({ variant, size, className }))}
			tabIndex={tabIndex}
			{...props}
		/>
	);
}

export { Toggle, toggleVariants };
