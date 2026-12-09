import {
	PaginationEllipsis as PaginationEllipsisPrimitive,
	PaginationLink as PaginationLinkPrimitive,
	PaginationList as PaginationListPrimitive,
	PaginationNext as PaginationNextPrimitive,
	PaginationPrevious as PaginationPreviousPrimitive,
	Pagination as PaginationPrimitive,
} from "@ui-sdk/react/pagination";
import { ChevronLeftIcon, ChevronRightIcon, MoreHorizontalIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";
import { buttonVariants } from "@/components/ui/button";

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className" | "children"> & { className?: string };

/**
 * The current page takes the outline look of a `Button`, every other page and step the ghost look.
 * `buttonVariants` styles the parts, and not a `Button` rendered into them, because a part owns its
 * element, role and state attributes. A step at its end is `aria-disabled`, never `disabled`, so it
 * stays focusable: the same dimming as `Button`'s `disabled:`, on the attribute UI SDK sets.
 */
const stepClass =
	"aria-disabled:pointer-events-none aria-disabled:opacity-50 has-data-[icon=inline-end]:pr-1.5 has-data-[icon=inline-start]:pl-1.5";

function Pagination({
	className,
	"aria-label": ariaLabel = "pagination",
	...props
}: Omit<ComponentProps<typeof PaginationPrimitive>, "className"> & { className?: string }) {
	return (
		<PaginationPrimitive
			aria-label={ariaLabel}
			data-slot="pagination"
			className={cn("mx-auto flex w-full justify-center", className)}
			{...props}
		/>
	);
}

function PaginationList({
	className,
	...props
}: Omit<ComponentProps<typeof PaginationListPrimitive>, "className"> & { className?: string }) {
	return (
		<PaginationListPrimitive
			data-slot="pagination-list"
			className={cn("flex flex-wrap items-center justify-center gap-x-0.5 gap-y-1", className)}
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
					buttonVariants({ variant: state.current ? "outline" : "ghost", size: "icon" }),
					className,
				)
			}
			{...props}
		/>
	);
}

/** The text of a step shows from `sm` up. Below, the chevron stays, and the label names it. */
function PaginationPrevious({
	className,
	...props
}: Styled<ComponentProps<typeof PaginationPreviousPrimitive>>) {
	return (
		<PaginationPreviousPrimitive
			aria-label="Go to previous page"
			className={cn(buttonVariants({ variant: "ghost" }), stepClass, className)}
			{...props}
		>
			<ChevronLeftIcon data-icon="inline-start" />
			<span className="hidden sm:block">Previous</span>
		</PaginationPreviousPrimitive>
	);
}

function PaginationNext({
	className,
	...props
}: Styled<ComponentProps<typeof PaginationNextPrimitive>>) {
	return (
		<PaginationNextPrimitive
			aria-label="Go to next page"
			className={cn(buttonVariants({ variant: "ghost" }), stepClass, className)}
			{...props}
		>
			<span className="hidden sm:block">Next</span>
			<ChevronRightIcon data-icon="inline-end" />
		</PaginationNextPrimitive>
	);
}

/** UI SDK gives the ellipsis no `data-slot`, and hides it from screen readers. */
function PaginationEllipsis({
	className,
	...props
}: Styled<ComponentProps<typeof PaginationEllipsisPrimitive>>) {
	return (
		<PaginationEllipsisPrimitive
			data-slot="pagination-ellipsis"
			className={cn(
				"flex size-8 items-center justify-center [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		>
			<MoreHorizontalIcon />
		</PaginationEllipsisPrimitive>
	);
}

export { PaginationItem } from "@ui-sdk/react/pagination";
export {
	Pagination,
	PaginationEllipsis,
	PaginationLink,
	PaginationList,
	PaginationNext,
	PaginationPrevious,
};
