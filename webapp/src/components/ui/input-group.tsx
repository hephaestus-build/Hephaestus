import { InputClear, InputGroup as Group } from "@ui-sdk/react/input";
import { cva, type VariantProps } from "class-variance-authority";
import { SearchIcon, XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { Button, buttonVariants } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { partClass } from "@/components/ui/part-class";
import { Textarea } from "@/components/ui/textarea";

/**
 * `soft`: the gray field a filter's popover searches in, for a search that filters a list beside it.
 */
const inputGroupVariants = cva("", {
	variants: {
		variant: {
			default: "",
			soft: "bg-input/30",
			/** Where the field helps and must not lead, such as the filter of a sidebar. Its icon and its hint name it. */
			quiet: "border-transparent bg-sidebar-accent shadow-none",
		},
	},
	defaultVariants: {
		variant: "default",
	},
});

/**
 * **Use it** when a field needs a unit, an icon, or an action such as Clear.
 * **Not for** a label or an error. Use Field around the group.
 *
 * The field comes first in the tab order. Pressing the unit or an icon focuses the field.
 * Use InputGroupClear to clear just this field and put focus back in it.
 * For a search, use SearchInput.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/input)
 */
function InputGroup({
	className,
	variant,
	...props
}: React.ComponentProps<typeof Group> & VariantProps<typeof inputGroupVariants>) {
	return (
		<Group
			render={<div role="group" />}
			data-variant={variant ?? "default"}
			className={partClass(
				cn(
					// Only hide the browser's second clear button when the SDK supplies one.
					"[&:has([data-slot=input-clear])_input::-webkit-search-cancel-button]:appearance-none",
					"group/input-group field-surface relative flex h-9 w-full min-w-0 items-center transition-colors outline-none has-[:is(input,textarea):focus-visible]:border-ring has-[:is(input,textarea):focus-visible]:ring-2 has-[:is(input,textarea):focus-visible]:ring-focus-halo has-[:is(input,textarea)[aria-invalid=true]]:border-destructive has-[>[data-align=block-end]]:h-auto has-[>[data-align=block-end]]:flex-col has-[>[data-align=block-start]]:h-auto has-[>[data-align=block-start]]:flex-col has-[>textarea]:h-auto data-disabled:bg-input/50 data-disabled:opacity-50 dark:data-disabled:bg-input/80 has-[>[data-align=block-end]]:[&>input]:pt-3 has-[>[data-align=block-start]]:[&>input]:pb-3 has-[>[data-align=inline-end]]:[&>input]:pe-1.5 has-[>[data-align=inline-start]]:[&>input]:ps-1.5",
					inputGroupVariants({ variant }),
				),
				className,
			)}
			{...props}
		/>
	);
}

const inputGroupAddonVariants = cva(
	"flex h-auto cursor-text items-center justify-center gap-2 py-1.5 text-sm font-medium text-muted-foreground select-none [&>kbd]:rounded-[calc(var(--radius)-5px)] [&>svg:not([class*='size-'])]:size-4",
	{
		variants: {
			align: {
				"inline-start": "order-first ps-2 has-[>button]:ms-[-0.3rem] has-[>kbd]:ms-[-0.15rem]",
				"inline-end": "order-last pe-2 has-[>button]:me-[-0.3rem] has-[>kbd]:me-[-0.15rem]",
				"block-start":
					"order-first w-full justify-start px-2.5 pt-2 group-has-[>input]/input-group:pt-2 [.border-b]:pb-2",
				"block-end":
					"order-last w-full justify-start px-2.5 pb-2 group-has-[>input]/input-group:pb-2 [.border-t]:pt-2",
			},
		},
		defaultVariants: {
			align: "inline-start",
		},
	},
);

/** Places an icon, unit, or action beside the input or on a separate line. */
function InputGroupAddon({
	className,
	align = "inline-start",
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof inputGroupAddonVariants>) {
	return (
		<div
			data-slot="input-group-addon"
			data-align={align}
			className={cn(inputGroupAddonVariants({ align }), className)}
			{...props}
		/>
	);
}

/** Runs an action beside a field. Set type to submit to send the enclosing form. */
function InputGroupButton({
	className,
	type = "button",
	variant = "ghost",
	size = "xs",
	...props
}: Omit<React.ComponentProps<typeof Button>, "size" | "type"> & {
	size?: "xs" | "sm" | "icon-xs" | "icon-sm";
	type?: "button" | "submit" | "reset";
}) {
	return (
		<Button
			type={type}
			size={size}
			data-size={size}
			variant={variant}
			className={cn("shadow-none", size === "xs" && "px-1.5", className)}
			{...props}
		/>
	);
}

/** Clears the current input on press or Escape. Give it a name such as “Clear search”. */
function InputGroupClear({
	className,
	children,
	tabIndex = 0,
	...props
}: Omit<React.ComponentProps<typeof InputClear>, "aria-label" | "aria-labelledby" | "children"> &
	AccessibleNameProps & { children?: React.ReactNode }) {
	return (
		<InputClear
			tabIndex={tabIndex}
			className={partClass(
				cn(buttonVariants({ variant: "ghost", size: "icon-xs" }), "me-1"),
				className,
			)}
			{...props}
		>
			{children ?? <XIcon aria-hidden />}
		</InputClear>
	);
}

/** Displays a unit or prefix. Include its meaning in the field label or description. */
function InputGroupText({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			className={cn(
				"flex items-center gap-2 text-sm text-muted-foreground [&_svg]:pointer-events-none [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		/>
	);
}

/** One line of text. The group draws the focus ring. */
function InputGroupInput({ className, ...props }: React.ComponentProps<typeof Input>) {
	return (
		<Input
			className={cn(
				"h-full flex-1 rounded-none border-0 bg-transparent shadow-none ring-0 focus-visible:ring-0 disabled:bg-transparent aria-invalid:ring-0 dark:bg-transparent dark:disabled:bg-transparent",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * A search field with a magnifier and a clear button. Name it with a label or `aria-label`.
 * `className` and `variant` style the group. Every other prop goes to the input.
 */
function SearchInput({
	className,
	variant,
	...props
}: Omit<React.ComponentProps<typeof InputGroupInput>, "type"> &
	VariantProps<typeof inputGroupVariants>) {
	return (
		<InputGroup variant={variant} className={className}>
			<InputGroupAddon>
				<SearchIcon aria-hidden />
			</InputGroupAddon>
			<InputGroupInput type="search" {...props} />
			<InputGroupClear aria-label="Clear search" />
		</InputGroup>
	);
}

/** A growing text area that shares the frame with its actions. */
function InputGroupTextarea({ className, ...props }: React.ComponentProps<typeof Textarea>) {
	return (
		<Textarea
			className={cn(
				"flex-1 resize-none rounded-none border-0 bg-transparent py-2 shadow-none ring-0 focus-visible:ring-0 disabled:bg-transparent aria-invalid:ring-0 dark:bg-transparent dark:disabled:bg-transparent",
				className,
			)}
			{...props}
		/>
	);
}

export {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupClear,
	InputGroupInput,
	InputGroupText,
	InputGroupTextarea,
	SearchInput,
};
