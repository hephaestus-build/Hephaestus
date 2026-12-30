import type { ReactElement } from "react";

import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { formatUtcShortDay, formatUtcShortMonth, timeAgo } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

import { MarkLink } from "./MarkLink";
import type { DateSpan } from "./time-buckets";

export interface Milestone {
	key: string;
	/** Its name: "v1.0.0". */
	label: string;
	at: Date;
	/** A step toward a milestone, such as a release candidate: a tick, with no name on the line. */
	minor?: boolean;
	/** One fact beside the name in the list: "212 changes by 9 people". */
	detail?: string;
}

export interface MilestoneTimelineProps {
	milestones: readonly Milestone[];
	/** The time the line covers. */
	span: DateSpan;
	/** What a milestone is: `{ one: "release", many: "releases" }`. */
	noun?: { one: string; many: string };
	/** How many of the latest milestones the list under the line names. */
	listed?: number;
	/** Where a milestone leads: what went into it. */
	milestoneLink?: (milestone: Milestone) => ReactElement | undefined;
	className?: string;
}

const RELEASE = { one: "release", many: "releases" };

/** Names on the line need this share of its width each, or they run into each other. */
const NAME_ROOM = 0.11;
/**
 * Where a name stands over its mark. Near an end of the line it grows inward, so it stays inside
 * the picture. A narrow line carries no names: the list under it has them.
 */
function nameSide(at: number): string {
	if (at > 0.85) {
		return "right-0";
	}
	return at < 0.15 ? "left-0" : "left-1/2 -translate-x-1/2";
}

/**
 * Milestones on a line of time, the gaps to scale: how often something ships and when the last
 * one was. Steps toward a milestone are ticks, so thirty release candidates in a month do not
 * bury the release they led to.
 *
 * The line is a picture. The latest milestones stand under it by name, each a link, with the
 * count of the rest.
 */
export function MilestoneTimeline({
	milestones,
	span,
	noun = RELEASE,
	listed = 4,
	milestoneLink,
	className,
}: MilestoneTimelineProps) {
	const now = useNow();
	const from = span.from.getTime();
	const length = Math.max(1, span.to.getTime() - from);
	const position = (at: Date) => Math.min(1, Math.max(0, (at.getTime() - from) / length));
	const inSpan = milestones
		.filter(({ at }) => at.getTime() >= from && at.getTime() < span.to.getTime())
		.sort((a, b) => b.at.getTime() - a.at.getTime());
	const major = inSpan.filter(({ minor }) => minor !== true);
	const named = (major.length > 0 ? major : inSpan).slice(0, listed);
	// Newest first, a name goes on the line only where the last name leaves it room.
	const onLine = new Set<string>();
	let edge = Infinity;
	for (const milestone of major) {
		const at = position(milestone.at);
		if (edge - at >= NAME_ROOM) {
			onLine.add(milestone.key);
			edge = at;
		}
	}
	const months: number[] = [];
	const start = new Date(from);
	for (
		let month = Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1);
		month < span.to.getTime();
		month = Date.UTC(new Date(month).getUTCFullYear(), new Date(month).getUTCMonth() + 1)
	) {
		months.push(month);
	}
	const everyMonth = Math.ceil(months.length / 6);
	return (
		<div className={cn("@container space-y-3", className)}>
			<div aria-hidden className="relative h-14">
				<span className="absolute inset-x-0 top-8 h-px bg-border" />
				{months.map((month, index) => (
					<span
						key={month}
						className="absolute top-8 left-(--at) h-1.5 w-px bg-border"
						style={{ "--at": `${position(new Date(month)) * 100}%` }}
					>
						{index % everyMonth === 0 && (
							<span className="absolute top-2 -translate-x-1/2 text-xs whitespace-nowrap text-muted-foreground">
								{formatUtcShortMonth(new Date(month))}
							</span>
						)}
					</span>
				))}
				{inSpan.map((milestone) => {
					const words = `${milestone.label}, ${formatUtcShortDay(milestone.at)}`;
					const left = { "--at": `${position(milestone.at) * 100}%` };
					return milestone.minor === true ? (
						<MarkLink
							key={milestone.key}
							link={milestoneLink?.(milestone)}
							label={words}
							className="absolute top-6.5 left-(--at) h-3 w-0.5 -translate-x-1/2 rounded-full bg-muted-foreground hover:bg-highlight"
							style={left}
						/>
					) : (
						<MarkLink
							key={milestone.key}
							link={milestoneLink?.(milestone)}
							label={words}
							className="absolute top-6.5 left-(--at) size-3 -translate-x-1/2 rounded-full bg-foreground ring-2 ring-background hover:bg-highlight"
							style={left}
						>
							{onLine.has(milestone.key) && (
								<span
									className={cn(
										"absolute bottom-4 hidden text-xs font-medium whitespace-nowrap text-foreground @xl:block",
										nameSide(position(milestone.at)),
									)}
								>
									{milestone.label}
								</span>
							)}
						</MarkLink>
					);
				})}
			</div>
			{inSpan.length === 0 ? (
				<p className="text-sm text-muted-foreground">No {noun.many} in this time</p>
			) : (
				<ul className="grid gap-x-6 gap-y-1.5 text-sm @xl:grid-cols-2">
					{named.map((milestone) => (
						<li key={milestone.key} className="flex min-w-0 flex-wrap items-baseline gap-x-2">
							<span className="font-medium">
								<InlineLink render={milestoneLink?.(milestone)}>{milestone.label}</InlineLink>
							</span>
							<span className="text-xs text-muted-foreground">
								{timeAgo(milestone.at, now)}
								{milestone.detail !== undefined && ` · ${milestone.detail}`}
							</span>
						</li>
					))}
					{inSpan.length > named.length && (
						<li className="text-xs text-muted-foreground">
							and {formatNumber(inSpan.length - named.length)} more{" "}
							{inSpan.length - named.length === 1 ? noun.one : noun.many} on the line
						</li>
					)}
				</ul>
			)}
		</div>
	);
}
