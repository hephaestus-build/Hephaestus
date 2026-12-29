import {
	Toolbar as Root,
	ToolbarButton as Action,
	ToolbarLink as Link,
	ToolbarSeparator as Divider,
	ToolbarGroup as Group,
	ToolbarInput as Field,
} from "@ui-sdk/react/toolbar";
import type { ComponentProps } from "react";

import { buttonVariants } from "@/components/ui/button";
import { entryControl, partClass } from "@/components/ui/part-class";

/**
 * **Use it** for a set of commands that share one Tab stop, such as document tools.
 * **Not for** a row of actions that each need a Tab stop. Use ButtonGroup.
 *
 * Name the toolbar and each icon button. The arrow keys follow the orientation.
 * A ToggleGroup can join the same focus order. Put a text field last so the arrows
 * can move its caret. Use ToolbarButton to render a menu trigger.
 *
 * [APG toolbar](https://www.w3.org/WAI/ARIA/apg/patterns/toolbar/) · [UI SDK](https://ui-sdk.dev/docs/react/components/toolbar)
 */
function Toolbar({
	className,
	variant = "default",
	...props
}: ComponentProps<typeof Root> & { variant?: "default" | "bare" }) {
	return (
		<Root
			className={partClass(
				variant === "bare"
					? "flex w-full"
					: "inline-flex max-w-full flex-wrap items-center gap-0.5 rounded-xl border bg-card p-1 text-card-foreground shadow-xs data-vertical:flex-col",
				className,
			)}
			{...props}
		/>
	);
}

/** Runs a command. An unavailable command stays discoverable with the arrow keys. */
function ToolbarButton({ className, ...props }: ComponentProps<typeof Action>) {
	return (
		<Action
			className={partClass(
				buttonVariants({
					variant: "ghost",
					size: "sm",
					className: "min-w-8 aria-disabled:opacity-50",
				}),
				className,
			)}
			{...props}
		/>
	);
}

/** Names related commands and can disable them together. */
function ToolbarGroup({ className, ...props }: ComponentProps<typeof Group>) {
	return (
		<Group
			className={partClass(
				"inline-flex min-w-0 items-center gap-0.5 data-vertical:flex-col",
				className,
			)}
			{...props}
		/>
	);
}

/** Separates adjacent groups along the toolbar axis. */
function ToolbarSeparator({ className, ...props }: ComponentProps<typeof Divider>) {
	return (
		<Divider
			className={partClass(
				"shrink-0 bg-border data-vertical:mx-1 data-vertical:h-5 data-vertical:w-px data-horizontal:my-1 data-horizontal:h-px data-horizontal:w-5",
				className,
			)}
			{...props}
		/>
	);
}

/** A short editable value within the toolbar's keyboard navigation. */
function ToolbarInput({ className, ...props }: ComponentProps<typeof Field>) {
	return (
		<Field
			className={partClass(`${entryControl} h-9 max-w-36 aria-disabled:opacity-50`, className)}
			{...props}
		/>
	);
}
/** An ordinary link in the toolbar's arrow-key order. */
function ToolbarLink({ className, ...props }: ComponentProps<typeof Link>) {
	return (
		<Link
			className={partClass(
				"cursor-pointer rounded-sm focus-visible:outline-2 focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

export { Toolbar, ToolbarLink, ToolbarButton, ToolbarGroup, ToolbarSeparator, ToolbarInput };
