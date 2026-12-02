import { paginationRange } from "@ui-sdk/core/pagination";
import { ChevronLeftIcon, ChevronRightIcon } from "lucide-react";
import type { ComponentProps, ReactElement, ReactNode } from "react";

import { Button, buttonVariants } from "@/components/ui/button";
import {
	Pagination,
	PaginationContent,
	PaginationEllipsis,
	PaginationItem,
} from "@/components/ui/pagination";

interface TablePaginationCommonProps {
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
				renderPageLink: (page: number, props: ComponentProps<"a">) => ReactElement;
				onPageChange?: never;
		  }
	);

interface PageControlProps {
	page: number;
	label: string;
	current?: boolean;
	size?: "default" | "icon";
	children: ReactNode;
	onPageChange?: (page: number) => void;
	renderPageLink?: (page: number, props: ComponentProps<"a">) => ReactElement;
}

function PageControl({
	page,
	label,
	current,
	size = "icon",
	children,
	onPageChange,
	renderPageLink,
}: PageControlProps) {
	if (renderPageLink) {
		return renderPageLink(page, {
			"aria-current": current === true ? "page" : undefined,
			"aria-label": label,
			className: buttonVariants({ variant: current === true ? "outline" : "ghost", size }),
			children,
		});
	}
	return (
		<Button
			variant={current === true ? "outline" : "ghost"}
			size={size}
			aria-label={label}
			aria-current={current === true ? "page" : undefined}
			onClick={() => onPageChange?.(page)}
		>
			{children}
		</Button>
	);
}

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
	const currentPage = page + 1;
	const items = paginationRange({ page: currentPage, pageCount: totalPages });

	return (
		<Pagination className={className}>
			<PaginationContent className="flex-wrap justify-center gap-y-1">
				<PaginationItem>
					{page <= 0 ? (
						<Button variant="ghost" aria-label="Go to previous page" disabled>
							<ChevronLeftIcon data-icon="inline-start" />
							<span className="hidden sm:block">Previous</span>
						</Button>
					) : (
						<PageControl
							page={page - 1}
							label="Go to previous page"
							size="default"
							onPageChange={onPageChange}
							renderPageLink={renderPageLink}
						>
							<ChevronLeftIcon data-icon="inline-start" />
							<span className="hidden sm:block">Previous</span>
						</PageControl>
					)}
				</PaginationItem>
				{items.map((item) => (
					<PaginationItem key={item}>
						{typeof item === "number" ? (
							<PageControl
								page={item - 1}
								label={`Go to page ${item}`}
								current={item === currentPage}
								onPageChange={onPageChange}
								renderPageLink={renderPageLink}
							>
								{item}
							</PageControl>
						) : (
							<PaginationEllipsis />
						)}
					</PaginationItem>
				))}
				<PaginationItem>
					{page >= totalPages - 1 ? (
						<Button variant="ghost" aria-label="Go to next page" disabled>
							<span className="hidden sm:block">Next</span>
							<ChevronRightIcon data-icon="inline-end" />
						</Button>
					) : (
						<PageControl
							page={page + 1}
							label="Go to next page"
							size="default"
							onPageChange={onPageChange}
							renderPageLink={renderPageLink}
						>
							<span className="hidden sm:block">Next</span>
							<ChevronRightIcon data-icon="inline-end" />
						</PageControl>
					)}
				</PaginationItem>
			</PaginationContent>
		</Pagination>
	);
}
