import type { ComponentProps, ReactElement } from "react";

import { cn } from "cn";

/**
 * **Use it** to show the facts about one subject, such as the account and time of an audit event.
 * **Not for** comparing several records. Use Table for columns or Item for a list of records with actions.
 *
 * Give each value a short label. By default, the label moves above the value in a narrow panel.
 * Use compact rows for short metadata, stacked rows for explanations, and a grid for facts of equal weight.
 *
 * [HTML description list](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/dl)
 */
function DescriptionList({
	className,
	variant = "default",
	size = "default",
	...props
}: ComponentProps<"dl"> & {
	/** Compact keeps two columns. Stacked emphasizes the label. Grid fits as many pairs as the panel allows. */
	variant?: "default" | "compact" | "stacked" | "grid";
	/** Use sm for secondary facts inside an existing record. */
	size?: "default" | "sm";
}) {
	return (
		<dl
			data-slot="description-list"
			data-variant={variant}
			className={cn(
				"@container/details w-full min-w-0 text-start",
				size === "sm" ? "text-xs" : "text-sm",
				variant === "default" &&
					"divide-y divide-border/70 *:gap-x-4 *:gap-y-1 *:py-3 [&>div:first-child]:pt-0 [&>div:last-child]:pb-0",
				variant === "compact" &&
					"grid grid-cols-[fit-content(40%)_minmax(0,1fr)] gap-x-3 gap-y-1 *:col-span-full *:grid-cols-subgrid",
				variant === "grid" &&
					"grid grid-cols-[repeat(auto-fit,minmax(min(100%,14rem),1fr))] gap-x-6 gap-y-4 *:content-start *:gap-y-0.5 [&>div>dt]:text-xs",
				variant === "stacked" &&
					"grid gap-4 [&>div>dd]:text-muted-foreground [&>div>dt]:font-medium [&>div>dt]:text-foreground",
				className,
			)}
			{...props}
		/>
	);
}

/** A term and its value. Put links and other rich content in the value. */
function DescriptionListRow({
	label,
	icon,
	children,
	className,
	...props
}: ComponentProps<"div"> & {
	label: string;
	/** Optional decorative icon for an explanation. The text aligns with the start of the label. */
	icon?: ReactElement;
}) {
	return (
		<div
			data-slot="description-list-row"
			className={cn(
				"grid min-w-0 wrap-anywhere",
				icon
					? "grid-cols-[2rem_minmax(0,1fr)] gap-x-3 gap-y-0.5"
					: "grid-cols-1 @xs/details:[[data-variant=default]>&]:grid-cols-[min(32%,9rem)_minmax(0,1fr)]",
				className,
			)}
			{...props}
		>
			<dt
				className={cn(
					"text-muted-foreground @max-xs/details:text-xs @max-xs/details:leading-5 @max-xs/details:font-medium",
					icon && "col-span-2 flex items-center gap-3 font-medium text-foreground",
				)}
			>
				{icon && (
					<span
						aria-hidden
						data-slot="description-list-icon"
						className="inline-flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground [&_svg]:size-4"
					>
						{icon}
					</span>
				)}
				{label}
			</dt>
			<dd className={cn("min-w-0", icon && "col-start-2 leading-relaxed")}>{children}</dd>
		</div>
	);
}

export { DescriptionList, DescriptionListRow };
