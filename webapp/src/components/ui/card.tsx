import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import { cva, type VariantProps } from "class-variance-authority";
import type * as React from "react";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";

const cardVariants = cva(
	"group/card flex min-w-0 flex-col gap-(--card-spacing) overflow-hidden rounded-xl border bg-card py-(--card-spacing) text-sm text-card-foreground [--card-spacing:--spacing(4)] has-[>[data-band]]:pt-0 has-[>img:first-child]:pt-0 has-[>img:last-child]:pb-0 data-[size=sm]:[--card-spacing:--spacing(4)] sm:[--card-spacing:--spacing(6)]",
	{
		variants: {
			variant: {
				default: "",
				muted: "bg-muted/40",
				interactive:
					"transition-colors duration-150 ease-out hover:border-foreground/20 hover:bg-accent/50 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring active:bg-accent motion-reduce:transition-none",
				destructive: "border-destructive/50",
				// The dashed edge says the space is meant to hold something.
				dashed: "border-dashed border-control-edge",
			},
			/** Remove vertical padding and gaps when a table or image supplies its own edges. */
			flush: {
				true: "gap-0 py-0",
				false: "",
			},
		},
		defaultVariants: {
			variant: "default",
			flush: false,
		},
	},
);

/**
 * **Use it** when a subject has its own heading, details and actions that belong together, such as a workspace setting.
 * **Not for** every section on a page. Use a heading and space between sections. Use Item for repeated rows or Table to compare values.
 *
 * Put a setting beside its name in CardAction. Put actions that apply to the whole card in CardFooter.
 * For one destination, use `variant="interactive"` and `render={<a href="…" />}`. Keep other controls outside that link.
 */
function Card({
	className,
	size = "default",
	variant = "default",
	flush = false,
	render,
	...props
}: ElementProps<"div"> &
	VariantProps<typeof cardVariants> & {
		/** Use compact spacing for a small summary in a grid. */
		size?: "default" | "sm";
	}) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "card",
				"data-size": size,
				"data-variant": variant,
				className: cn(cardVariants({ variant, flush, className })),
			},
			props,
		),
		render,
	);
}

/** The title and description share their row with an optional action. */
function CardHeader({
	className,
	band = false,
	...props
}: React.ComponentProps<"div"> & {
	/** A tinted strip flush to the card's top edge, divided from the body below. */
	band?: boolean;
}) {
	return (
		<div
			data-slot="card-header"
			data-band={band || undefined}
			className={cn(
				"group/card-header @container/card-header grid auto-rows-min items-start gap-x-3 gap-y-1 px-(--card-spacing) has-[>[data-slot=card-action]]:grid-cols-[minmax(0,1fr)_fit-content(45%)] [.border-b]:pb-(--card-spacing)",
				band && "border-b bg-muted/40 pt-(--card-spacing)",
				className,
			)}
			{...props}
		/>
	);
}

/** Pass a heading to `render` at the level the surrounding page needs. */
function CardTitle({ className, render, ...props }: ElementProps<"div">) {
	return renderElement(
		"div",
		mergeProps(
			{
				"data-slot": "card-title",
				className: cn(
					"min-w-0 text-base leading-snug font-semibold wrap-anywhere group-data-[size=sm]/card:text-sm",
					className,
				),
			},
			props,
		),
		render,
	);
}

/** Short supporting text below the title. */
function CardDescription({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="card-description"
			className={cn(
				"min-w-0 text-sm leading-normal wrap-anywhere text-muted-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** An optional control at the inline end of the header. */
function CardAction({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="card-action"
			className={cn(
				"col-start-2 row-start-1 min-w-0 self-start justify-self-end wrap-anywhere group-has-data-[slot=card-description]/card-header:row-end-3",
				className,
			)}
			{...props}
		/>
	);
}

/** The body, inset to line up with the header. */
function CardContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="card-content"
			className={cn("min-w-0 px-(--card-spacing) wrap-anywhere", className)}
			{...props}
		/>
	);
}

/** Aligns actions at the bottom of cards that share a row. */
function CardFooter({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="card-footer"
			className={cn(
				"mt-auto flex flex-wrap items-center gap-2 px-(--card-spacing) [.border-t]:pt-(--card-spacing)",
				className,
			)}
			{...props}
		/>
	);
}

export { Card, CardAction, CardContent, CardDescription, CardFooter, CardHeader, CardTitle };
