import {
	PaginationEllipsis as PaginationEllipsisPrimitive,
	PaginationLink as PaginationLinkPrimitive,
	PaginationItem,
	PaginationList as PaginationListPrimitive,
	PaginationNext as PaginationNextPrimitive,
	PaginationPrevious as PaginationPreviousPrimitive,
	Pagination as PaginationPrimitive,
} from "@ui-sdk/react/pagination";
import { ChevronLeftIcon, ChevronRightIcon, MoreHorizontalIcon } from "lucide-react";
import type { ComponentProps, ReactElement } from "react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className" | "children"> & { className?: string };

// The SDK's default window has seven pages and gaps, plus two steps. Keep all nine
// on one row at 320 px, even inside a panel with 16 px of padding on each side.
const cellSize = "size-(--page-size)";
const pageControl = cn(
	buttonVariants({ variant: "ghost", size: "icon" }),
	cellSize,
	"aria-disabled:pointer-events-none aria-disabled:opacity-50",
);
const stepClass = cn(
	pageControl,
	"@lg/pagination:w-auto @lg/pagination:gap-1.5 @lg/pagination:px-2",
);

export interface PaginationLinks {
	/** The destination for a one-based page number. */
	getHref: (page: number) => string;
	/** The router link for the same destination. Disabled steps have no destination. */
	renderLink?: (props: ComponentProps<"a">, state: { page: number }) => ReactElement;
}

/**
 * **Use it** to move between pages of results with a known page count.
 * **Not for** switching views of the same record. Use Tabs.
 *
 * Pages start at 1. Pass `getHref` for links and `renderLink` to use a router.
 * Without a URL the controls are buttons. With one page or fewer the navigation disappears.
 * The default list includes steps, page numbers and gaps. Supply children for a custom list.
 * Use `siblings` and `boundaries` to limit the range in a small panel.
 * During a refresh, set `disabled` to keep the current page and block duplicate requests.
 *
 * [UI SDK](https://ui-sdk.dev/docs/react/components/pagination)
 */
function Pagination({
	className,
	children,
	renderLink,
	"aria-label": ariaLabel = "pagination",
	...props
}: Omit<ComponentProps<typeof PaginationPrimitive>, "className" | "total" | "pageSize"> & {
	pageCount: number;
	className?: string;
	renderLink?: PaginationLinks["renderLink"];
}) {
	if (props.pageCount <= 1) {
		return null;
	}
	// Without the attribute, Safari's default Tab order skips a <button>. A link needs none.
	const control = props.getHref === undefined ? { tabIndex: 0 } : { render: renderLink };
	return (
		<PaginationPrimitive
			aria-label={ariaLabel}
			className={cn("@container/pagination mx-auto flex w-full justify-center", className)}
			{...props}
		>
			{children ?? (
				<PaginationList>
					{({ items }) => (
						<>
							<PaginationItem>
								<PaginationPrevious {...control} />
							</PaginationItem>
							{items.map((item) => (
								<PaginationItem key={item}>
									{typeof item === "number" ? (
										<PaginationLink page={item} {...control} />
									) : (
										<PaginationEllipsis />
									)}
								</PaginationItem>
							))}
							<PaginationItem>
								<PaginationNext {...control} />
							</PaginationItem>
						</>
					)}
				</PaginationList>
			)}
		</PaginationPrimitive>
	);
}

/** Read `items` in the render function to keep page numbers and gaps in SDK order. */
function PaginationList({
	className,
	...props
}: Omit<ComponentProps<typeof PaginationListPrimitive>, "className"> & { className?: string }) {
	return (
		<PaginationListPrimitive
			className={cn(
				"flex flex-wrap items-center justify-center gap-1 [--page-size:--spacing(9)] *:flex @max-sm/pagination:[--page-size:--spacing(8)] @max-xs/pagination:gap-x-0.5 @max-xs/pagination:[--page-size:--spacing(7)]",
				className,
			)}
			{...props}
		/>
	);
}

/** The page's number is the label, as `Go to page 3`, and the text of the link. */
function PaginationLink({
	className,
	page,
	...props
}: Styled<ComponentProps<typeof PaginationLinkPrimitive>>) {
	return (
		<PaginationLinkPrimitive
			page={page}
			aria-label={`Go to page ${page}`}
			className={(state) =>
				cn(
					pageControl,
					"w-auto min-w-(--page-size) whitespace-nowrap tabular-nums",
					state.current &&
						"border-brand/30 bg-highlight-wash font-semibold text-highlight hover:bg-highlight-wash hover:text-highlight",
					className,
				)
			}
			{...props}
		/>
	);
}

/** The previous step keeps its accessible name when the container fits only a chevron. */
function PaginationPrevious({
	className,
	...props
}: Styled<ComponentProps<typeof PaginationPreviousPrimitive>>) {
	return (
		<PaginationPreviousPrimitive
			aria-label="Go to previous page"
			className={cn(stepClass, className)}
			{...props}
		>
			<ChevronLeftIcon aria-hidden className="rtl:rotate-180" />
			<span className="hidden @lg/pagination:block">Previous</span>
		</PaginationPreviousPrimitive>
	);
}

/** Move forward one page. The step stays focusable on the last page. */
function PaginationNext({
	className,
	...props
}: Styled<ComponentProps<typeof PaginationNextPrimitive>>) {
	return (
		<PaginationNextPrimitive
			aria-label="Go to next page"
			className={cn(stepClass, className)}
			{...props}
		>
			<span className="hidden @lg/pagination:block">Next</span>
			<ChevronRightIcon aria-hidden className="rtl:rotate-180" />
		</PaginationNextPrimitive>
	);
}

/** UI SDK hides the ellipsis from screen readers. */
function PaginationEllipsis({
	className,
	...props
}: Styled<ComponentProps<typeof PaginationEllipsisPrimitive>>) {
	return (
		<PaginationEllipsisPrimitive
			className={cn(cellSize, "flex items-center justify-center text-muted-foreground", className)}
			{...props}
		>
			<MoreHorizontalIcon className="size-4" />
		</PaginationEllipsisPrimitive>
	);
}

/** Wrap each step, page or gap in its own list item. */
export { PaginationItem } from "@ui-sdk/react/pagination";
export {
	Pagination,
	PaginationEllipsis,
	PaginationLink,
	PaginationList,
	PaginationNext,
	PaginationPrevious,
};
