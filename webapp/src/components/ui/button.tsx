import { Button as ButtonPrimitive } from "@ui-sdk/react/button";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps, MouseEvent, MouseEventHandler, ReactNode } from "react";

import { cn } from "cn";
import { Spinner } from "@/components/ui/spinner";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

/**
 * ⚠️ Diverges from the shadcn registry — `shadcn add button` drops the following; re-apply them.
 *
 * 1. `quiet`, the ghost that rests at muted contrast for an action beside the content it acts on,
 *    and comes up to full contrast on hover.
 * 2. `destructive-outline` and `warning-outline`, one outlined shape in each status tone.
 * 3. `size="inline"`, a button that sits inside a sentence.
 * 4. The `shape` axis.
 * 5. `aria-pressed` is styled wherever `aria-expanded` is, in the dark theme too: a pressed toggle
 *    rendered as a Button has to look pressed, and upstream styles only the expanded case.
 * 6. `highlight`, the accent a practice surface carries at most one of — `webapp/DESIGN.md`
 *    § Practice surfaces palette owns when a surface may wear it.
 * 7. The transition lists the colour and shadow properties that change on hover and focus, and the
 *    `scale` of the press, not `all`. `all` also transitions `visibility` and `opacity`, so a button
 *    inside a container that turns visible stays hidden for one frame, and a button that becomes
 *    disabled fades to it.
 * 8. `pending`, for a button whose action is in flight. Upstream leaves a caller to disable the
 *    button and render a `<Spinner />` in it, so each call site timed its own spinner or flashed it
 *    for a quick action. `webapp/DESIGN.md` § Loading and errors owns the rule; see `Button`.
 * 9. `outline` compounds `dark:focus-visible:border-ring`. Its `dark:border-input` comes later than
 *    the base `focus-visible:border-ring` at the same specificity, so the focused edge lost the ring
 *    colour in the dark theme (WCAG 2.2 SC 2.4.7).
 * 10. `tabIndex={0}`, which a caller can override. Safari's default Tab order skips a `<button>`
 *    or a link without it (only Option-Tab reaches them).
 * 11. The press scales the button to 0.97 (`webapp/DESIGN.md` § Motion), except under reduced motion.
 */
const buttonVariants = cva(
	"group/button inline-flex shrink-0 items-center justify-center rounded-lg border border-transparent bg-clip-padding text-sm font-medium whitespace-nowrap transition-[color,background-color,border-color,text-decoration-color,box-shadow,scale] duration-150 ease-out outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 disabled:pointer-events-none disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 motion-safe:active:scale-[0.97] dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
	{
		variants: {
			variant: {
				// Plain `hover:`, not `[a]:hover:` — that variant compiles to `&:is(a):hover`, which gives
				// hover feedback to a button rendered as a link and to no other.
				default: "bg-primary text-primary-foreground hover:bg-primary/80",
				outline:
					"border-border bg-background hover:bg-muted hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground aria-pressed:bg-muted aria-pressed:text-foreground dark:border-input dark:bg-input/30 dark:hover:bg-input/50 dark:focus-visible:border-ring dark:aria-expanded:bg-muted dark:aria-pressed:bg-muted",
				secondary:
					"bg-secondary text-secondary-foreground hover:bg-secondary/80 aria-expanded:bg-secondary aria-expanded:text-secondary-foreground aria-pressed:bg-secondary aria-pressed:text-secondary-foreground",
				ghost:
					"hover:bg-muted hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground aria-pressed:bg-muted aria-pressed:text-foreground dark:hover:bg-muted/50",
				quiet:
					"text-muted-foreground hover:bg-muted hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground aria-pressed:bg-muted aria-pressed:text-foreground dark:hover:bg-muted/50",
				destructive:
					"bg-destructive text-white hover:bg-destructive/90 focus-visible:ring-destructive/20 dark:bg-destructive/70 dark:focus-visible:ring-destructive/40",
				"destructive-outline":
					"border-destructive/30 bg-background text-destructive hover:bg-destructive/10 hover:text-destructive focus-visible:ring-destructive/20 dark:bg-input/30 dark:hover:bg-destructive/20 dark:focus-visible:ring-destructive/40",
				"warning-outline":
					"border-warning/30 bg-background text-warning hover:bg-warning/10 hover:text-warning focus-visible:ring-warning/20 dark:bg-input/30 dark:hover:bg-warning/20 dark:focus-visible:ring-warning/40",
				link: "text-primary underline-offset-4 hover:underline",
				highlight: "bg-highlight text-highlight-foreground hover:bg-highlight/90",
			},
			size: {
				default:
					"h-8 gap-1.5 px-2.5 has-data-[icon=inline-end]:pr-2 has-data-[icon=inline-start]:pl-2",
				xs: "h-6 gap-1 rounded-[min(var(--radius-md),10px)] px-2 text-xs in-data-[slot=button-group]:rounded-lg has-data-[icon=inline-end]:pr-1.5 has-data-[icon=inline-start]:pl-1.5 [&_svg:not([class*='size-'])]:size-3",
				sm: "h-7 gap-1 rounded-[min(var(--radius-md),12px)] px-2.5 text-xs in-data-[slot=button-group]:rounded-lg has-data-[icon=inline-end]:pr-1.5 has-data-[icon=inline-start]:pl-1.5 [&_svg:not([class*='size-'])]:size-3.5",
				lg: "h-9 gap-1.5 px-2.5 has-data-[icon=inline-end]:pr-3 has-data-[icon=inline-start]:pl-3",
				// A button that sits inside a sentence: no height, no padding box, and the type size inherited
				// from the prose around it. `text-[length:inherit]` and not `text-inherit` — that one sets
				// the *colour*, and since it wins the merge against a variant it repaints `variant="link"`
				// from `text-primary` to the surrounding grey.
				inline: "h-auto gap-1 rounded-sm p-0 text-[length:inherit] font-normal",
				icon: "size-8",
				"icon-xs":
					"size-6 rounded-[min(var(--radius-md),10px)] in-data-[slot=button-group]:rounded-lg [&_svg:not([class*='size-'])]:size-3",
				"icon-sm":
					"size-7 rounded-[min(var(--radius-md),12px)] in-data-[slot=button-group]:rounded-lg",
				"icon-lg": "size-9",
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
 * `pending` acts at once and shows itself late. At once, the button ignores activation, so a second
 * press cannot send the action twice. It stays focusable through `focusableWhenDisabled`: a native
 * `disabled` would drop the focus of the reader who just pressed it. The caller's label confirms the
 * press at once ("Saving…"). The `<Spinner />` takes the place of the leading icon only after a
 * second, then stays for at least half a second (`usePendingSpinner`), because a spinner that appears
 * and vanishes reads as a fault.
 *
 * `pending` is the only source of the pending state. UI SDK would also hold a button pending while a
 * Promise that `onClick` returns runs, so the wrapper drops that return value: an `async` handler
 * that opens a dialog and waits would otherwise leave its button busy behind the dialog.
 * UI SDK has no way to opt out yet (https://github.com/vercel-labs/ui/issues/1184).
 */
function Button({
	className,
	variant = "default",
	size = "default",
	shape = "default",
	pending = false,
	disabled = false,
	focusableWhenDisabled = false,
	tabIndex = 0,
	onClick,
	children,
	...props
}: Omit<ComponentProps<typeof ButtonPrimitive>, "onClick" | "className" | "children"> &
	VariantProps<typeof buttonVariants> & {
		className?: string;
		children?: ReactNode;
		pending?: boolean;
		onClick?: MouseEventHandler<HTMLButtonElement>;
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
			focusableWhenDisabled={focusableWhenDisabled || pending}
			tabIndex={tabIndex}
			onClick={
				onClick &&
				((event) => {
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The element is a `<button>` unless a caller's `render` swaps it, and the callers' handlers take a button's event.
					onClick(event as MouseEvent<HTMLButtonElement>);
				})
			}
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
