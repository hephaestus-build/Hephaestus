import { mergeProps, renderElement } from "@ui-sdk/react/primitive";
import { ChevronRightIcon, MoreHorizontalIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";

/**
 * **Use it** for a path from the parent pages to the current page.
 * **Not for** changing pages in a result set. Use Pagination.
 *
 * Link the ancestors and end with BreadcrumbPage. A location inside a page can use
 * `aria-current="location"`. Give each navigation landmark a distinct name.
 *
 * [APG breadcrumb](https://www.w3.org/WAI/ARIA/apg/patterns/breadcrumb/)
 */
function Breadcrumb({ className, ...props }: React.ComponentProps<"nav">) {
	return (
		<nav aria-label="breadcrumb" data-slot="breadcrumb" className={cn(className)} {...props} />
	);
}

/** Order the path from the outermost ancestor to the current page. */
function BreadcrumbList({
	className,
	compact = false,
	...props
}: React.ComponentProps<"ol"> & {
	/** Keep a panel path on one line. Put earlier levels in a menu when space runs out. */
	compact?: boolean;
}) {
	return (
		<ol
			data-slot="breadcrumb-list"
			className={cn(
				"flex min-w-0 items-center text-sm wrap-anywhere text-muted-foreground",
				compact
					? "flex-nowrap gap-1 [&_[data-slot=breadcrumb-page]]:truncate"
					: "flex-wrap gap-1.5",
				className,
			)}
			{...props}
		/>
	);
}

/** Wrap one link or the current page. Put separators between items. */
function BreadcrumbItem({ className, ...props }: React.ComponentProps<"li">) {
	return (
		<li
			data-slot="breadcrumb-item"
			className={cn("inline-flex min-w-0 items-center gap-1", className)}
			{...props}
		/>
	);
}

/** Link to an ancestor. Pass a router link to `render` to keep client-side navigation. */
function BreadcrumbLink({ className, render, ...props }: ElementProps<"a">) {
	return renderElement(
		"a",
		mergeProps(
			{
				"data-slot": "breadcrumb-link",
				className: cn(
					"min-h-6 content-center rounded-sm text-start underline-offset-3 transition-colors hover:text-highlight hover:underline focus-visible:text-highlight focus-visible:underline focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
					className,
				),
			},
			props,
		),
		render,
	);
}

/** Mark the current page as text. Use `aria-current="location"` for a location within a page. */
function BreadcrumbPage({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="breadcrumb-page"
			aria-current="page"
			className={cn("font-medium text-foreground", className)}
			{...props}
		/>
	);
}

/** A decorative divider. Custom children must not contain controls or information. */
function BreadcrumbSeparator({ children, className, ...props }: React.ComponentProps<"li">) {
	return (
		<li
			data-slot="breadcrumb-separator"
			role="presentation"
			aria-hidden="true"
			className={cn("shrink-0 text-muted-foreground/70 [&>svg]:size-3", className)}
			{...props}
		>
			{children ?? <ChevronRightIcon className="rtl:rotate-180" />}
		</li>
	);
}

/** A visual gap. Give a menu that expands it its own accessible name. */
function BreadcrumbEllipsis({ className, ...props }: React.ComponentProps<"span">) {
	return (
		<span
			data-slot="breadcrumb-ellipsis"
			role="presentation"
			aria-hidden="true"
			className={cn("flex size-5 items-center justify-center [&>svg]:size-4", className)}
			{...props}
		>
			<MoreHorizontalIcon />
		</span>
	);
}

export {
	Breadcrumb,
	BreadcrumbEllipsis,
	BreadcrumbItem,
	BreadcrumbLink,
	BreadcrumbList,
	BreadcrumbPage,
	BreadcrumbSeparator,
};
