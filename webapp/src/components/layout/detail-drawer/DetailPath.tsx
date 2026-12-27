import { Fragment } from "react";

import { InlineLink } from "@/components/common/InlineLink";
import {
	BreadcrumbEllipsis,
	BreadcrumbItem,
	BreadcrumbList,
	BreadcrumbPage,
	BreadcrumbSeparator,
} from "@/components/ui/breadcrumb";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";

export interface DetailPathCrumb {
	label: string;
	/** The depth to close down to: 0 is the page, 1 the first level over it. */
	depth: number;
}

/**
 * What a level is handed so its header can say where it sits: the crumbs behind it and the close.
 */
export interface LevelPath {
	/** The page and the levels behind this one, outermost first. */
	behind: DetailPathCrumb[];
	/** Closes the stack down to a depth; a crumb closes it down to its own. */
	onClose: (depth: number) => void;
}

export interface DetailPathProps extends LevelPath {
	/** What this level is: "Group", "Practice", "All practice groups". */
	current: string;
	className?: string;
}

/** Show the nearest parent beside the current location. On narrow panels, earlier levels share a menu. */
export function DetailPath({ behind, current, onClose, className }: DetailPathProps) {
	const earlier = behind.slice(0, -1);
	return (
		<div className="@container/path min-w-0 flex-1">
			<BreadcrumbList aria-label="Path" compact className={className}>
				{earlier.length > 0 && (
					<>
						<BreadcrumbItem className="shrink-0 @md/path:hidden">
							<DropdownMenu>
								<DropdownMenuTrigger
									render={<Button size="icon-sm" variant="quiet" aria-label="Earlier levels" />}
								>
									<BreadcrumbEllipsis />
								</DropdownMenuTrigger>
								<DropdownMenuContent align="start">
									{earlier.map(({ depth, label }) => (
										<DropdownMenuItem key={depth} onSelect={() => onClose(depth)}>
											{label}
										</DropdownMenuItem>
									))}
								</DropdownMenuContent>
							</DropdownMenu>
						</BreadcrumbItem>
						<BreadcrumbSeparator className="@md/path:hidden" />
					</>
				)}
				{behind.map(({ depth, label }, index) => {
					const collapse = index < earlier.length ? "hidden @md/path:inline-flex" : undefined;
					return (
						<Fragment key={depth}>
							<BreadcrumbItem className={collapse}>
								<InlineLink
									className="min-h-7 min-w-0 truncate text-muted-foreground"
									title={label}
									onClick={() => onClose(depth)}
								>
									{label}
								</InlineLink>
							</BreadcrumbItem>
							<BreadcrumbSeparator className={collapse} />
						</Fragment>
					);
				})}
				<BreadcrumbItem className="max-w-1/2 shrink-0">
					<BreadcrumbPage aria-current="location" title={current}>
						{current}
					</BreadcrumbPage>
				</BreadcrumbItem>
			</BreadcrumbList>
		</div>
	);
}
