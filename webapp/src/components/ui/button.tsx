import { type ButtonActionDetails, Button as ButtonPrimitive } from "@ui-sdk/react/button";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps, MouseEvent, ReactNode } from "react";

import { cn } from "cn";
import { Spinner } from "@/components/ui/spinner";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

// A transition on all properties would delay visibility changes and fade disabled controls.
const OUTLINE_REST = "border-button-outline-edge bg-button-outline shadow-xs active:shadow-none";
// A gap separates the ring from a fill that can have the same colour. The ring and its offset together
// take the 3 px of every other focus ring.
const FILLED_FOCUS =
	"focus-visible:border-background focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-1 focus-visible:ring-offset-background";

/** 44 px for a finger, drawn smaller. The invisible edge meets the one of a button 8 px away. */
const TOUCH = "relative pointer-coarse:before:absolute";
const TOUCH_36 = `${TOUCH} pointer-coarse:before:-inset-y-1 pointer-coarse:before:inset-x-0`;
/** Only a button that stands alone: beside a neighbour the wide edge would take its press. */
const TOUCH_24 = `${TOUCH} pointer-coarse:only:before:-inset-2.5`;
const TOUCH_32 = `${TOUCH} pointer-coarse:before:-inset-y-1.5 pointer-coarse:before:inset-x-0`;

// A table cell sizes its column from the smallest width of its content. A label that may break
// anywhere has a smallest width of one character. So in a cell the label stays on one line.
const buttonVariants = cva(
	"group/button inline-flex max-w-full shrink-0 items-center justify-center rounded-md border border-transparent bg-clip-padding text-sm font-medium wrap-anywhere whitespace-normal transition-[color,background-color,border-color,text-decoration-color,box-shadow,scale] duration-150 ease-out outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo disabled:pointer-events-none disabled:opacity-50 in-[td,th]:whitespace-nowrap aria-disabled:not-aria-busy:opacity-50 aria-invalid:border-destructive motion-safe:active:scale-[0.97] [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
	{
		variants: {
			variant: {
				// Plain `hover:`, not `[a]:hover:` — that variant compiles to `&:is(a):hover`, which gives
				// hover feedback to a button rendered as a link and to no other.
				default: `${FILLED_FOCUS} bg-primary text-primary-foreground hover:bg-primary-hover`,
				outline: `${OUTLINE_REST} hover:bg-button-outline-hover hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground data-pressed:bg-muted data-pressed:text-foreground`,
				action: `${OUTLINE_REST} hover:not-active:not-data-pressed:border-highlight hover:not-active:not-data-pressed:bg-highlight-wash hover:not-active:not-data-pressed:text-highlight [&:is(:active,[data-pressed])]:border-primary [&:is(:active,[data-pressed])]:bg-primary [&:is(:active,[data-pressed])]:text-primary-foreground`,
				secondary:
					"bg-secondary text-secondary-foreground hover:bg-secondary-hover aria-expanded:bg-secondary aria-expanded:text-secondary-foreground data-pressed:bg-secondary data-pressed:text-secondary-foreground",
				ghost:
					"hover:bg-button-ghost-hover hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground data-pressed:bg-muted data-pressed:text-foreground",
				quiet:
					"text-muted-foreground hover:bg-button-ghost-hover hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground data-pressed:bg-muted data-pressed:text-foreground",
				destructive: `${FILLED_FOCUS} bg-destructive-fill text-destructive-foreground hover:bg-destructive-hover`,
				"destructive-outline":
					"border-destructive/30 bg-button-outline text-destructive hover:bg-badge-destructive",
				"warning-outline":
					"border-warning/30 bg-button-outline text-warning hover:bg-badge-warning",
				link: "text-highlight underline-offset-4 hover:underline",
			},
			size: {
				default: `${TOUCH_36} min-h-9 gap-1.5 px-2.5 py-1 has-data-[icon=inline-end]:pe-2 has-data-[icon=inline-start]:ps-2`,
				xs: `${TOUCH_24} min-h-6 gap-1 rounded-[min(var(--radius-md),10px)] px-2 text-xs in-data-[slot=button-group]:rounded-md has-data-[icon=inline-end]:pe-1.5 has-data-[icon=inline-start]:ps-1.5 [&_svg:not([class*='size-'])]:size-3`,
				sm: `${TOUCH_32} min-h-8 gap-1 rounded-md px-2.5 in-data-[slot=button-group]:rounded-md has-data-[icon=inline-end]:pe-1.5 has-data-[icon=inline-start]:ps-1.5 [&_svg:not([class*='size-'])]:size-3.5`,
				lg: "min-h-10 gap-1.5 px-2.5 has-data-[icon=inline-end]:pe-3 has-data-[icon=inline-start]:ps-3",
				// A button that sits inside a sentence: no height, no padding box, and the type size inherited
				// from the prose around it. `text-[length:inherit]` and not `text-inherit` — that one sets
				// the *colour*, and since it wins the merge against a variant it repaints `variant="link"`
				// from `text-highlight` to the surrounding grey.
				inline: "h-auto gap-1 rounded-sm p-0 text-[length:inherit] font-normal",
				icon: `${TOUCH} size-9 pointer-coarse:before:-inset-1`,
				"icon-xs": `${TOUCH_24} size-6 rounded-[min(var(--radius-md),10px)] in-data-[slot=button-group]:rounded-md [&_svg:not([class*='size-'])]:size-3`,
				"icon-sm": `${TOUCH} size-8 rounded-md in-data-[slot=button-group]:rounded-md pointer-coarse:before:-inset-1.5`,
				"icon-lg": "size-10",
			},
			// Applied after `size`, so the pill overrides whatever radius the size chose.
			shape: {
				default: "",
				pill: "rounded-full",
			},
		},
		defaultVariants: {
			variant: "default",
			size: "default",
			shape: "default",
		},
	},
);

/**
 * **Use it** to run one action. Start with a verb, such as “Save changes”.
 * **Not for** a list of actions. Use DropdownMenu. For navigation, pass a link to `render`.
 *
 * Use one primary action per task. Name an icon-only button with `aria-label`.
 * Set `pending` and update the label when work starts. Pending keeps focus, ignores
 * further presses and replaces a leading icon with a spinner after a second.
 *
 * [APG button](https://www.w3.org/WAI/ARIA/apg/patterns/button/) · [UI SDK](https://ui-sdk.dev/docs/react/components/button)
 */
function Button({
	className,
	variant = "default",
	size = "default",
	shape = "default",
	pending = false,
	disabled = false,
	focusableWhenDisabled = false,
	// Safari otherwise skips buttons in the default Tab order.
	tabIndex = 0,
	onClick,
	children,
	...props
}: Omit<ComponentProps<typeof ButtonPrimitive>, "onClick" | "className" | "children"> &
	VariantProps<typeof buttonVariants> & {
		className?: string;
		children?: ReactNode;
		pending?: boolean;
		onClick?: (event: MouseEvent<HTMLButtonElement>, details: ButtonActionDetails) => void;
	}) {
	const showSpinner = usePendingSpinner(pending);
	return (
		<ButtonPrimitive
			className={cn(
				buttonVariants({ variant, size, shape }),
				"[&>[data-slot=spinner]+svg]:hidden",
				className,
			)}
			disabled={disabled || pending}
			aria-busy={pending || undefined}
			focusableWhenDisabled={focusableWhenDisabled || pending}
			tabIndex={tabIndex}
			// A handler may await a dialog. Only explicit pending should block its opener (vercel-labs/ui#1184).
			onClick={
				onClick &&
				((event, details) => {
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The element is a `<button>` unless a caller's `render` swaps it, and the callers' handlers take a button's event.
					onClick(event as MouseEvent<HTMLButtonElement>, details);
				})
			}
			data-variant={variant}
			{...props}
			// A press on a disabled button starts nothing, not even in a part that renders it: a tooltip
			// trigger would take it as a press and keep the reason shut until the pointer left.
			{...((disabled || pending) && { onPointerDown: undefined, onMouseDown: undefined })}
		>
			{showSpinner && <Spinner data-slot="spinner" data-icon="inline-start" />}
			{children}
		</ButtonPrimitive>
	);
}

export { Button, buttonVariants };
