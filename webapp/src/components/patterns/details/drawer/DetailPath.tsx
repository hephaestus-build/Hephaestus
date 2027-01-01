import { Fragment, type ReactNode } from "react";

import { cn } from "cn";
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

export interface DetailPathCrumb {
	label: string;
	/** The depth to close down to: 0 is the page, 1 the first level over it. */
	depth: number;
	/** The label names a person or their work, so the page tools do not read it (ADR 0170). */
	personal?: boolean;
}

/** What stood where this level stands, before a link put this level there. */
export interface LevelTrailEntry {
	label: ReactNode;
	/** The mark of the thing in the list of earlier ones: a tool's mark, a face, a place's mark. */
	mark?: ReactNode;
	/** The label names a person or their work. */
	personal?: boolean;
}

/**
 * What a level is handed so its header can say where it sits: the crumbs behind it and the close.
 */
export interface LevelPath {
	/** The page and the levels behind this one, outermost first. */
	behind: DetailPathCrumb[];
	/** Closes the stack down to a depth; a crumb closes it down to its own. */
	onClose: (depth: number) => void;
	/**
	 * The way to this level when links replaced what stood here, oldest first. The crumbs name the
	 * levels and never the way, so the path is as long after five steps as after one.
	 */
	trail?: { entries: LevelTrailEntry[]; onBackTo: (index: number) => void };
}

export interface DetailPathProps extends Omit<LevelPath, "trail"> {
	/** What this level is: "Group", "Practice", "All practice groups". */
	current: string;
	/** `current` names a person or their work. */
	currentPersonal?: boolean;
	className?: string;
}

/**
 * The path of a drawer level: the page and the levels behind it, then what this level is.
 *
 * **Use it** through `DetailDrawerHeader` or `LevelHeader`, which place it beside the dismiss button.
 * **Not for** the place of a page in the app: a page has `PageBack`. Not for a path that a tool gives, such as folders: use `Breadcrumb`.
 *
 * A crumb closes the stack down to its level. On a narrow path the earlier crumbs go into a menu behind
 * the button "Show full path". In a header under 36rem the path is the current location alone, and the
 * menu holds the rest.
 */
export function DetailPath({
	behind,
	current,
	currentPersonal = false,
	onClose,
	className,
}: DetailPathProps) {
	const earlier = behind.slice(0, -1);
	return (
		<div className="@container/path min-w-0 flex-1">
			<BreadcrumbList aria-label="Path" current="location" compact className={className}>
				{/* Two menus, and the width shows one: a hidden entry would still take the arrow keys. */}
				<PathMenu
					crumbs={earlier}
					onClose={onClose}
					className="@max-xl/drawer-heading:hidden @md/path:hidden"
				/>
				<PathMenu
					crumbs={behind}
					onClose={onClose}
					className="hidden @max-xl/drawer-heading:inline-flex"
				/>
				{behind.map(({ depth, label, personal = false }, index) => {
					const collapse =
						index < earlier.length
							? "hidden @md/path:inline-flex @max-xl/drawer-heading:hidden!"
							: "@max-xl/drawer-heading:hidden";
					return (
						<Fragment key={depth}>
							<BreadcrumbItem className={collapse} data-agent-hidden={personal ? "" : undefined}>
								<InlineLink
									tone="muted"
									lines={1}
									className="min-h-7"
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
				<BreadcrumbItem
					className="max-w-1/2 shrink-0 @max-xl/drawer-heading:max-w-full @max-xl/drawer-heading:shrink"
					data-agent-hidden={currentPersonal ? "" : undefined}
				>
					<BreadcrumbPage title={current}>{current}</BreadcrumbPage>
				</BreadcrumbItem>
			</BreadcrumbList>
		</div>
	);
}

/** The crumbs that the path has no room for, with the separator that follows them. */
function PathMenu({
	crumbs,
	onClose,
	className,
}: {
	crumbs: DetailPathCrumb[];
	onClose: (depth: number) => void;
	className: string;
}) {
	if (crumbs.length === 0) {
		return null;
	}
	return (
		<>
			<BreadcrumbItem className={cn("shrink-0", className)}>
				<DropdownMenu>
					<DropdownMenuTrigger
						render={<Button size="icon-sm" variant="quiet" aria-label="Show full path" />}
					>
						<BreadcrumbEllipsis />
					</DropdownMenuTrigger>
					<DropdownMenuContent align="start">
						{crumbs.map(({ depth, label, personal = false }) => (
							<DropdownMenuItem
								key={depth}
								data-agent-hidden={personal ? "" : undefined}
								onSelect={() => onClose(depth)}
							>
								{label}
							</DropdownMenuItem>
						))}
					</DropdownMenuContent>
				</DropdownMenu>
			</BreadcrumbItem>
			<BreadcrumbSeparator className={className} />
		</>
	);
}
