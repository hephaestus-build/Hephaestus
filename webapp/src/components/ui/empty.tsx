import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "cn";

const emptyVariants = cva(
	"flex w-full min-w-0 flex-1 flex-col items-center justify-center gap-4 rounded-lg p-6 text-center text-balance",
	{
		variants: {
			variant: {
				plain: "",
				outlined: "border border-dashed",
			},
		},
		defaultVariants: {
			variant: "plain",
		},
	},
);

/**
 * **Use it** when a successful request returns no items or no results match a filter.
 * **Not for** a request that is still running or failed. Use Skeleton or Alert.
 *
 * Say what is missing and offer one useful next step. Use the plain variant inside a panel
 * that already has an edge.
 */
function Empty({
	className,
	variant = "plain",
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof emptyVariants>) {
	return (
		<div
			data-slot="empty"
			data-variant={variant}
			className={cn(emptyVariants({ variant, className }))}
			{...props}
		/>
	);
}

/** Groups an illustration, title and explanation. */
function EmptyHeader({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="empty-header"
			className={cn("flex w-full max-w-sm min-w-0 flex-col items-center gap-2", className)}
			{...props}
		/>
	);
}

const emptyMediaVariants = cva(
	"mb-2 flex shrink-0 items-center justify-center [&_svg]:pointer-events-none [&_svg]:shrink-0",
	{
		variants: {
			variant: {
				default: "bg-transparent",
				icon: "flex size-8 shrink-0 items-center justify-center rounded-lg bg-muted text-foreground [&_svg:not([class*='size-'])]:size-4",
			},
		},
		defaultVariants: {
			variant: "default",
		},
	},
);

/** An optional illustration. Use the icon variant for a small decorative symbol. */
function EmptyMedia({
	className,
	variant = "default",
	...props
}: React.ComponentProps<"div"> & VariantProps<typeof emptyMediaVariants>) {
	return (
		<div
			data-slot="empty-icon"
			data-variant={variant}
			className={cn(emptyMediaVariants({ variant, className }))}
			{...props}
		/>
	);
}

/** Name the missing content or describe the empty result. */
function EmptyTitle({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="empty-title"
			className={cn(
				"max-w-full text-base leading-snug font-semibold tracking-tight wrap-anywhere",
				className,
			)}
			{...props}
		/>
	);
}

/** Explain how this view fills or what the reader can try. */
function EmptyDescription({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="empty-description"
			className={cn(
				"max-w-full text-sm/relaxed wrap-anywhere text-muted-foreground [&>a]:underline [&>a]:underline-offset-4 [&>a:hover]:text-highlight",
				className,
			)}
			{...props}
		/>
	);
}

/** An optional next step, such as a button to clear filters. */
function EmptyContent({ className, ...props }: React.ComponentProps<"div">) {
	return (
		<div
			data-slot="empty-content"
			className={cn(
				"flex w-full max-w-sm min-w-0 flex-col items-center gap-2.5 text-sm text-balance",
				className,
			)}
			{...props}
		/>
	);
}

export { Empty, EmptyContent, EmptyDescription, EmptyHeader, EmptyMedia, EmptyTitle };
