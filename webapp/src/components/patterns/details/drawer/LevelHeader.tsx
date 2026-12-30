import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { rendersContent } from "@/lib/react-node";

import { DetailDrawerHeader, type LevelStep } from "./DetailDrawerHeader";
import type { LevelPath } from "./DetailPath";
import type { LevelInfo } from "./level-info";
import { type LevelFactList, LevelFacts } from "./LevelFacts";

export interface LevelHeaderProps {
	/** True below the top level, where dismissing returns to the drawer behind. */
	nested?: boolean;
	/** Where the level sits, from the host's `levelPathAt`. */
	path: LevelPath;
	/**
	 * What this level is, as the last crumb of its path names it: "Group", "Review". A level that is
	 * its own kind — a member, an activity category, the practice editor — is named by its title.
	 */
	current: string;
	/** The record's name; a level named by what it is leaves it out and is titled by `current`. */
	title?: ReactNode;
	/** A picture of what the record is, leading the title: a group's pill, a member's avatar. */
	mark?: ReactElement;
	/** The record's standing — badges, a trend — under the title, where text-like status goes. */
	chips?: ReactNode;
	/**
	 * The facts that decide, at most three. With them the header is one block: the mark stands
	 * beside the title and the facts, and the chips follow the title on its line. An empty list
	 * keeps that block for a record whose facts are not known yet.
	 */
	facts?: LevelFactList;
	/**
	 * One line under the standing: the work, the time, where the record came from, or what the level
	 * is for. It describes the drawer, so it stays under the title even beside a `mark`.
	 */
	description?: ReactNode;
	/**
	 * What the level is for, behind an (i) beside the title rather than as a line under it, so the
	 * level starts with its content. A screen reader still hears it as the drawer's description.
	 * Built with `levelInfo`.
	 */
	info?: LevelInfo;
	/**
	 * A summary beside the title when both fit. It wraps below on narrow panels.
	 */
	aside?: ReactElement;
	/** Previous and next row of the list under the stack, at the end of the path row. */
	step?: LevelStep;
	/** The actions of the level, at the end of the path row, where they stay in view. */
	actions?: ReactNode;
	/**
	 * The record is a person or their work, so the page tools read neither its name nor its facts
	 * (ADR 0170).
	 */
	personal?: boolean;
	/** The record is on its way: its name's shape stands in, and the drawer is named by what loads. */
	loading?: boolean;
}

/** A record name, its status and optional summary below the drawer path. */
export function LevelHeader({
	nested,
	path,
	current,
	title = current,
	mark,
	chips,
	facts,
	description,
	info,
	aside,
	step,
	actions,
	personal = false,
	loading = false,
}: LevelHeaderProps) {
	const heading = (
		<>
			{/* Keep the accessible name while the skeleton replaces the title. */}
			<DrawerTitle
				data-agent-hidden={personal && !loading ? "" : undefined}
				title={!loading && typeof title === "string" ? title : undefined}
				size="lg"
				className={cn("line-clamp-3 min-w-0 self-center", loading && "sr-only")}
			>
				{loading ? `Loading ${current.toLowerCase()}…` : title}
			</DrawerTitle>
			{loading && <Skeleton aria-hidden className="h-7 w-full max-w-md" />}
			{info && !loading && info.tip}
		</>
	);
	const standing = rendersContent(chips);
	return (
		<DetailDrawerHeader
			nested={nested}
			path={path}
			current={current}
			step={step}
			actions={actions}
			personal={personal}
		>
			<div className="flex min-w-0 flex-wrap items-start gap-3">
				<div className={cn("flex min-w-0 flex-1 flex-col gap-2", aside && "basis-64")}>
					{facts === undefined ? (
						<>
							<div className="flex min-w-0 items-start gap-2">
								{mark}
								{heading}
							</div>
							{/* `empty:hidden`: a badge that renders nothing for its value leaves no gap behind. */}
							{standing && (
								<div className="flex flex-wrap items-center gap-x-2 gap-y-1 empty:hidden">
									{chips}
								</div>
							)}
						</>
					) : (
						<div className="grid min-w-0 grid-cols-[auto_minmax(0,1fr)] items-center gap-x-3 gap-y-2 @xl:gap-y-0.5">
							{mark && <div className="flex self-start @xl:row-span-2">{mark}</div>}
							<div
								className={cn(
									"flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1",
									!mark && "col-span-2",
								)}
							>
								{heading}
								{standing && chips}
							</div>
							<div className={cn("col-span-2 min-w-0", mark && "@xl:col-span-1 @xl:col-start-2")}>
								{loading ? (
									<Skeleton aria-hidden className="h-5 w-full max-w-xs" />
								) : (
									<LevelFacts facts={facts} personal={personal} />
								)}
							</div>
						</div>
					)}
					{rendersContent(description) && (
						<DrawerDescription render={<div />}>
							<div className="flex flex-col gap-1">{description}</div>
						</DrawerDescription>
					)}
					{info && !rendersContent(description) && (
						<DrawerDescription render={<div />} className="sr-only">
							<p>{info.lead}</p>
							{info.content}
						</DrawerDescription>
					)}
				</div>
				{aside && <div className="w-full min-w-0 @lg/drawer-heading:w-auto">{aside}</div>}
			</div>
		</DetailDrawerHeader>
	);
}
