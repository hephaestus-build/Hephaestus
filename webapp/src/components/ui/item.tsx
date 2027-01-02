import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import { cva, type VariantProps } from "class-variance-authority";
import type * as React from "react";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";
import { Separator } from "@/components/ui/separator";

/** Group related rows. Render a ul or ol for list items, and use outline for a single frame. */
function ItemGroup({
	className,
	render,
	variant = "default",
	...props
}: ElementProps<"div"> & { variant?: "default" | "outline" }) {
	return renderElement(
		"div",
		mergeProps(
			{
				role: "list",
				"data-slot": "item-group",
				"data-variant": variant,
				className: cn(
					"flex w-full min-w-0 flex-col",
					variant === "outline"
						? "divide-y rounded-xl border bg-card [&>li:first-child>a[data-slot=item]]:rounded-t-xl [&>li:last-child>a[data-slot=item]]:rounded-b-xl"
						: "gap-4 has-[>[data-size=sm]]:gap-2.5 has-[>[data-size=xs]]:gap-2 has-[>[data-variant=row]]:gap-0",
					className,
				),
			},
			props,
		),
		render,
	);
}

/** A horizontal line between rows. Use decorative when the grouping is already clear. */
function ItemSeparator({ className, ...props }: React.ComponentProps<typeof Separator>) {
	return <Separator orientation="horizontal" className={cn("my-2", className)} {...props} />;
}

const itemVariants = cva(
	"group/item flex w-full min-w-0 flex-wrap items-center rounded-lg border text-start text-sm wrap-anywhere outline-hidden transition-colors duration-150 ease-out focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring motion-reduce:transition-none [a]:hover:bg-muted [a]:active:bg-accent",
	{
		variants: {
			variant: {
				default: "border-transparent",
				outline: "border-border",
				muted: "border-transparent bg-muted/50",
				interactive:
					"border-transparent not-disabled:hover:bg-muted/50 enabled:active:bg-accent disabled:opacity-50",
				row: "rounded-none border-0 border-border not-last:border-b",
			},
			size: {
				default: "gap-3 px-4 py-3",
				sm: "gap-2.5 px-3 py-2.5",
				xs: "gap-2 px-2.5 py-2 [[data-slot=menu-content]_&]:p-0",
			},
		},
		defaultVariants: {
			variant: "default",
			size: "default",
		},
	},
);

/**
 * **Use it** for one record with a title, supporting detail and optional actions.
 * **Not for** comparison across aligned columns. Use Table.
 *
 * Use `variant="row"` in an ItemGroup for a list with dividers.
 * Use `render` to make the whole item a link or button when it has one action.
 * With multiple actions, keep the row static and put the controls in ItemActions.
 */
function Item({
	className,
	variant = "default",
	size = "default",
	render,
	...props
}: ElementProps<"div"> & VariantProps<typeof itemVariants>) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "item",
				"data-variant": variant,
				"data-size": size,
				className: cn(itemVariants({ variant, size, className })),
			},
			props,
		),
		render,
	);
}

const itemMediaVariants = cva(
	"flex shrink-0 items-center justify-center gap-2 [&_svg]:pointer-events-none",
	{
		variants: {
			variant: {
				default: "bg-transparent",
				icon: "min-h-5 text-muted-foreground group-has-[[data-slot=item-description]]/item:self-start [&_svg:not([class*='size-'])]:size-4",
				image:
					"size-10 overflow-hidden rounded-sm group-data-[size=sm]/item:size-8 group-data-[size=xs]/item:size-6 [&_img]:size-full [&_img]:object-cover",
			},
		},
		defaultVariants: {
			variant: "default",
		},
	},
);

/** A leading thumbnail or icon aligned with the title. */
function ItemMedia({
	className,
	variant = "default",
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof itemMediaVariants>) {
	return (
		<div
			data-slot="item-media"
			data-variant={variant}
			className={cn(itemMediaVariants({ variant, className }))}
			{...props}
		/>
	);
}

const itemContentVariants = cva(
	"flex min-w-0 flex-1 flex-col gap-0.5 group-data-[size=xs]/item:gap-0 [&+[data-slot=item-content]]:flex-none",
	{
		variants: {
			measure: {
				name: "has-[+[data-slot=item-actions]]:basis-[min(9rem,55%)]",
				sentence: "has-[+[data-slot=item-actions]]:basis-[min(18rem,75%)]",
			},
		},
		defaultVariants: {
			measure: "name",
		},
	},
);

/**
 * The flexible column for one title and its description.
 *
 * `measure` is the width that the text keeps before the actions move below it. A name and a short
 * note stand beside the actions down to 9rem. Use `sentence` for a description that is a sentence:
 * it keeps 18rem or 75% of the row, so a worded action moves below it on a phone.
 */
function ItemContent({
	className,
	measure = "name",
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof itemContentVariants>) {
	return (
		<div
			data-slot="item-content"
			className={cn(itemContentVariants({ measure, className }))}
			{...props}
		/>
	);
}

/** The record’s name. Long names wrap alongside the actions. */
function ItemTitle({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="item-title"
			className={cn(
				"flex w-fit max-w-full min-w-0 flex-wrap items-center gap-2 text-sm font-medium wrap-anywhere underline-offset-4",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * Supporting text wraps in full. Limit the lines only for a preview that links to the full text.
 * A provider preview can render its heading beside its trigger, so the container permits block content.
 */
function ItemDescription({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="item-description"
			className={cn(
				"text-start text-sm font-normal wrap-anywhere text-muted-foreground group-data-[size=xs]/item:text-xs [&>a]:underline [&>a]:underline-offset-4 [&>a:hover]:text-highlight",
				className,
			)}
			{...props}
		/>
	);
}

/** Actions stay at the trailing edge when they wrap below the record. Keep them outside nested links. */
function ItemActions({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="item-actions"
			className={cn("ms-auto flex max-w-full min-w-0 flex-wrap items-center gap-2", className)}
			{...props}
		/>
	);
}

/** A full-width line above the record. */
function ItemHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="item-header"
			className={cn(
				"flex min-w-0 basis-full flex-wrap items-center justify-between gap-2",
				className,
			)}
			{...props}
		/>
	);
}

/** A full-width line below the record. */
function ItemFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="item-footer"
			className={cn(
				"flex min-w-0 basis-full flex-wrap items-center justify-between gap-2",
				className,
			)}
			{...props}
		/>
	);
}

export {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemFooter,
	ItemGroup,
	ItemHeader,
	ItemMedia,
	ItemSeparator,
	ItemTitle,
};
