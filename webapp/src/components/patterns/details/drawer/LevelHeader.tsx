import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { DrawerDescription, DrawerTitle } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { rendersContent } from "@/lib/react-node";

import { DetailDrawerHeader } from "./DetailDrawerHeader";
import type { LevelPath } from "./DetailPath";
import type { LevelInfo } from "./level-info";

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
	description,
	info,
	aside,
	loading = false,
}: LevelHeaderProps) {
	return (
		<DetailDrawerHeader nested={nested} path={path} current={current}>
			<div className="flex min-w-0 flex-wrap items-start gap-3">
				<div className={cn("flex min-w-0 flex-1 flex-col gap-2", aside && "basis-64")}>
					<div className="flex min-w-0 items-start gap-2">
						{mark}
						{/* Keep the accessible name while the skeleton replaces the title. */}
						<DrawerTitle
							title={!loading && typeof title === "string" ? title : undefined}
							size="lg"
							className={cn("line-clamp-3 min-w-0 self-center", loading && "sr-only")}
						>
							{loading ? `Loading ${current.toLowerCase()}` : title}
						</DrawerTitle>
						{loading && <Skeleton aria-hidden className="h-7 w-full max-w-md" />}
						{info && !loading && info.tip}
					</div>
					{/* `empty:hidden`: a badge that renders nothing for its value leaves no gap behind. */}
					{rendersContent(chips) && (
						<div className="flex flex-wrap items-center gap-x-2 gap-y-1 empty:hidden">{chips}</div>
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
