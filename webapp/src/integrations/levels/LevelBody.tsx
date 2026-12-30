import { ChevronRightIcon } from "lucide-react";
import type { ComponentProps, ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { LineTabCount } from "@/components/patterns/details/LineTabsRail";
import { Section } from "@/components/patterns/page/Section";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { DrawerBody } from "@/components/ui/drawer";
import { FOCUS_RING } from "@/components/ui/focus";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

/**
 * The body of a level under its header: its blocks, 24 px apart. Closed sections that follow each
 * other stand as one list, with no room between their lines.
 */
export function LevelBody({ className, ...props }: ComponentProps<typeof DrawerBody>) {
	return (
		<DrawerBody
			className={cn(
				"flex flex-col pt-2 [&>*+*]:mt-6 [&>[data-slot=level-section]+[data-slot=level-section]]:mt-0",
				className,
			)}
			{...props}
		/>
	);
}

function TitleWithCount({ title, count }: { title: string; count?: number }) {
	return (
		<>
			{title}
			<LineTabCount count={count} />
		</>
	);
}

export interface LevelBlockProps {
	/** Names the block. A block without a title is the first thing of the level, such as its picture. */
	title?: string;
	/** How many things the block holds, beside its title. */
	count?: number;
	/** One control for the whole block, at the end of the title line. */
	action?: ReactElement;
	children: ReactNode;
}

/** A block that is always open. The first screen of a level holds at most three. */
export function LevelBlock({ title, count, action, children }: LevelBlockProps) {
	if (title === undefined) {
		return <div data-slot="level-block">{children}</div>;
	}
	return (
		<Section
			data-slot="level-block"
			// One level under the title of the level.
			level={3}
			size="sm"
			title={<TitleWithCount title={title} count={count} />}
			actions={action}
		>
			{children}
		</Section>
	);
}

export interface LevelSectionProps {
	title: string;
	/** How many things the section holds. The reader sees it before the section opens. */
	count?: number;
	defaultOpen?: boolean;
	/** Called when the reader opens or closes the section, so the route can load it then. */
	onOpenChange?: ComponentProps<typeof Collapsible>["onOpenChange"];
	/** The section is open and its rows are not here yet. */
	loading?: boolean;
	children: ReactNode;
}

const MOST_LOADING_ROWS = 6;

/** One closed line with its count. It opens in place, below the first screen of the level. */
export function LevelSection({
	title,
	count,
	defaultOpen = false,
	onOpenChange,
	loading = false,
	children,
}: LevelSectionProps) {
	const rows = Math.min(count ?? 3, MOST_LOADING_ROWS);
	return (
		<div data-slot="level-section" className="border-t last:border-b">
			<Collapsible defaultOpen={defaultOpen} onOpenChange={onOpenChange}>
				<h3 className="text-sm font-medium">
					<CollapsibleTrigger
						className={cn(
							"group/section flex min-h-10 w-full items-center gap-2 rounded-sm text-start hover:text-highlight pointer-coarse:min-h-11",
							FOCUS_RING,
						)}
					>
						<ChevronRightIcon
							aria-hidden
							className="size-4 shrink-0 text-muted-foreground transition-transform duration-150 ease-enter group-data-open/section:rotate-90 motion-reduce:transition-none rtl:-scale-x-100"
						/>
						<span className="min-w-0 wrap-anywhere">
							<TitleWithCount title={title} count={count} />
						</span>
					</CollapsibleTrigger>
				</h3>
				<CollapsibleContent>
					<div className="pt-1 pb-4">
						{loading ? (
							<LoadingRegion label={`Loading ${title.toLowerCase()}…`}>
								<div className="flex flex-col gap-3">
									{Array.from({ length: rows }, (_, row) => (
										<Skeleton key={row} className="h-5 w-full" />
									))}
								</div>
							</LoadingRegion>
						) : (
							children
						)}
					</div>
				</CollapsibleContent>
			</Collapsible>
		</div>
	);
}
