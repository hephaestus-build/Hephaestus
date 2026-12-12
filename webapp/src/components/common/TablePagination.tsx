import type { ComponentProps, ReactElement } from "react";

import {
	Pagination,
	PaginationEllipsis,
	PaginationItem,
	PaginationLink,
	PaginationList,
	PaginationNext,
	PaginationPrevious,
} from "@/components/ui/pagination";

interface TablePaginationCommonProps {
	/** The current page, from 0. */
	page: number;
	totalPages: number;
	className?: string;
}

export type TablePaginationProps = TablePaginationCommonProps &
	(
		| {
				onPageChange: (page: number) => void;
				renderPageLink?: never;
		  }
		| {
				/** The link for a page, from 0. It sets the `href`, and takes the part's props as they are. */
				renderPageLink: (page: number, props: ComponentProps<"a">) => ReactElement;
				onPageChange?: never;
		  }
	);

/**
 * UI SDK renders anchors only when it has a `getHref`. The caller's link replaces the element, and
 * owns the real URL, so this one is never followed: it is dropped from the props before they reach
 * the caller (a router link takes an `href` for an external address).
 */
const placeholderHref = () => "#";

const withoutHref = ({ href: _href, ...props }: ComponentProps<"a">) => props;

export function TablePagination({
	page,
	totalPages,
	onPageChange,
	renderPageLink,
	className,
}: TablePaginationProps) {
	if (totalPages <= 1) {
		return null;
	}

	// As buttons, the parts keep `Button`'s `tabIndex={0}`: Safari's default Tab order skips a
	// `<button>`. Links need none, and UI SDK takes a step at its end out of the Tab order there.
	const asButton = { tabIndex: 0 };
	const link = (target: number) =>
		renderPageLink
			? {
					render: (props: ComponentProps<"a">): ReactElement =>
						renderPageLink(target - 1, withoutHref(props)),
				}
			: asButton;
	// A step at its end renders as UI SDK defines it: an anchor with no `href`, `aria-disabled`.
	const step = (target: number) =>
		renderPageLink
			? {
					render: (props: ComponentProps<"a">, state: { disabled: boolean }): ReactElement =>
						state.disabled ? <a {...props} /> : renderPageLink(target - 1, withoutHref(props)),
				}
			: asButton;

	return (
		<Pagination
			className={className}
			page={page + 1}
			pageCount={totalPages}
			{...(renderPageLink
				? { getHref: placeholderHref }
				: { onPageChange: (next: number) => onPageChange(next - 1) })}
		>
			<PaginationList>
				{({ items }) => (
					<>
						<PaginationItem>
							<PaginationPrevious {...step(page)} />
						</PaginationItem>
						{items.map((item) => (
							<PaginationItem key={item}>
								{typeof item === "number" ? (
									<PaginationLink page={item} {...link(item)} />
								) : (
									<PaginationEllipsis />
								)}
							</PaginationItem>
						))}
						<PaginationItem>
							<PaginationNext {...step(page + 2)} />
						</PaginationItem>
					</>
				)}
			</PaginationList>
		</Pagination>
	);
}
