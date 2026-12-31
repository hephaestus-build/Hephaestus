import { Fragment, type ReactElement } from "react";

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
import { InlineLink } from "@/components/ui/inline-link";

export interface StructurePathEntry {
	key: string;
	name: string;
	/** The link to it without content, such as a `DetailStackLink` to its level. */
	link: ReactElement;
}

export interface StructurePathProps {
	/** What holds it, outermost first. */
	parents: StructurePathEntry[];
	/** The thing itself, as text at the end. Leave it out where a title beside the path names it. */
	current?: string;
	className?: string;
}

/**
 * Where something sits in its tool: `atlas › platform › api`, on one line. The nearest parent stays
 * in view. On a narrow line, the parents before it share a menu.
 */
export function StructurePath({ parents, current, className }: StructurePathProps) {
	const earlier = parents.slice(0, -1);
	return (
		<div className="@container/path min-w-0">
			<BreadcrumbList aria-label="Location" current="location" compact className={className}>
				{earlier.length > 0 && (
					<>
						<BreadcrumbItem className="shrink-0 @sm/path:hidden">
							<DropdownMenu>
								<DropdownMenuTrigger
									render={<Button size="icon-sm" variant="quiet" aria-label="Show full location" />}
								>
									<BreadcrumbEllipsis />
								</DropdownMenuTrigger>
								<DropdownMenuContent align="start">
									{earlier.map(({ key, name, link }) => (
										<DropdownMenuItem key={key} render={link}>
											{name}
										</DropdownMenuItem>
									))}
								</DropdownMenuContent>
							</DropdownMenu>
						</BreadcrumbItem>
						<BreadcrumbSeparator className="@sm/path:hidden" />
					</>
				)}
				{parents.map(({ key, name, link }, index) => {
					const collapse = index < earlier.length ? "hidden @sm/path:inline-flex" : undefined;
					const last = index === parents.length - 1;
					return (
						<Fragment key={key}>
							<BreadcrumbItem className={collapse}>
								<InlineLink tone="muted" lines={1} title={name} render={link}>
									{/* A link is a block, so the line carries the height that centres its text. */}
									<span className="leading-7">{name}</span>
								</InlineLink>
							</BreadcrumbItem>
							{(!last || current !== undefined) && <BreadcrumbSeparator className={collapse} />}
						</Fragment>
					);
				})}
				{current !== undefined && (
					<BreadcrumbItem className="max-w-1/2 shrink-0">
						<BreadcrumbPage title={current}>{current}</BreadcrumbPage>
					</BreadcrumbItem>
				)}
			</BreadcrumbList>
		</div>
	);
}
