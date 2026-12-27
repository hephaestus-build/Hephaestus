import type { ComponentProps } from "react";

import { cn } from "cn";

/**
 * **Use it** to show the facts about one subject, such as the account and time of an audit event.
 * **Not for** comparing several records. Use Table for columns or Item for a list of records with actions.
 *
 * Give each value a short label. In a narrow panel the label moves above its value.
 *
 * [HTML description list](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/dl)
 */
function DescriptionList({ className, ...props }: ComponentProps<"dl">) {
	return (
		<dl
			data-slot="description-list"
			className={cn(
				"@container/details w-full min-w-0 divide-y divide-border/70 text-start text-sm",
				className,
			)}
			{...props}
		/>
	);
}

/** A term and its value. Put links and other rich content in the value. */
function DescriptionListRow({
	label,
	children,
	className,
	...props
}: ComponentProps<"div"> & { label: string }) {
	return (
		<div
			data-slot="description-list-row"
			className={cn(
				"grid min-w-0 grid-cols-1 gap-x-4 gap-y-1 py-3 wrap-anywhere first:pt-0 last:pb-0 @xs/details:grid-cols-[min(32%,9rem)_minmax(0,1fr)]",
				className,
			)}
			{...props}
		>
			<dt className="text-xs leading-5 font-medium text-muted-foreground @xs/details:text-sm @xs/details:font-normal">
				{label}
			</dt>
			<dd className="min-w-0 leading-5">{children}</dd>
		</div>
	);
}

export { DescriptionList, DescriptionListRow };
