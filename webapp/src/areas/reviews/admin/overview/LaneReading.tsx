import { cn } from "cn";
import type { LucideIcon } from "lucide-react";
import type { ComponentType, ReactElement, ReactNode } from "react";

import type { ReviewListTarget } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { LaneKey, type LaneTone } from "@/components/patterns/metrics/DayLanes";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { formatNumber } from "@/lib/numbers";

export interface ReadingPart {
	key: string;
	/** Formatted here, so a count, a price and a duration stand in the same place. */
	value: string;
	label: string;
	/** Drawn in the notes. A part of the bars has its tone instead. */
	icon?: ComponentType<{ className?: string; "aria-hidden"?: boolean }>;
	/** The part of the bars that this counts. */
	tone?: LaneTone;
	target?: ReviewListTarget;
	/** The recorded reasons, for a count that went wrong. */
	hint?: ReactNode;
}

/** The name, the figure of the period or of the day in view, and the change against the period before. */
export function LaneHeader({
	icon: Icon,
	label,
	link,
	value,
	change,
	lead = false,
}: {
	/** Absent in the brief form, which is the label of a button. */
	icon?: LucideIcon;
	label: string;
	link?: ReactElement;
	value: string;
	/** Absent for a single day, and where there is nothing to compare with. */
	change?: LaneChange;
	lead?: boolean;
}) {
	const Name = Icon ? "h4" : "span";
	return (
		<div className="min-w-0">
			<Name className="flex items-center gap-1.5 text-xs font-medium @4xl:text-sm">
				{Icon && <Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />}
				{link ? <InlineLink render={link}>{label}</InlineLink> : label}
			</Name>
			<div className="flex flex-wrap items-baseline gap-x-2">
				<span
					className={cn(
						"font-semibold tracking-tight whitespace-nowrap",
						lead ? "text-2xl @4xl:text-3xl" : "text-base @4xl:text-lg",
					)}
				>
					{value}
				</span>
				{change && (
					<span className="inline-flex items-center gap-0.5 text-xs text-muted-foreground">
						<span aria-hidden className="whitespace-nowrap">
							{change.up ? "+" : "−"}
							{change.text}
						</span>
						<span className="sr-only">{change.words}</span>
					</span>
				)}
			</div>
		</div>
	);
}

/** What the figure consists of. A coloured mark means the same in every lane. */
export function LaneReading({
	label,
	parts,
	workspaceSlug,
	children,
}: {
	label: string;
	parts: readonly ReadingPart[];
	workspaceSlug: string;
	children?: ReactNode;
}) {
	return (
		<div className="grid w-full min-w-0 gap-1 text-sm">
			{parts.length === 0 && (
				<span className="text-xs text-muted-foreground @4xl:hidden">Nothing to show</span>
			)}
			{parts.length > 0 && (
				<ul aria-label={label} className="flex flex-wrap gap-x-4 gap-y-0.5">
					{parts.map(({ key, value, label: word, tone, target, hint }) => {
						const body = (
							<>
								{tone && <LaneKey tone={tone} />}
								<span>
									<span className="font-medium">{value}</span>{" "}
									<span className="font-normal text-muted-foreground">{word}</span>
								</span>
							</>
						);
						const link = target && (
							<InlineLink
								tone="action"
								render={<ReviewListLink workspaceSlug={workspaceSlug} destination={target} />}
							>
								{body}
							</InlineLink>
						);
						return (
							<li key={key} className="inline-flex items-center gap-1.5">
								{link && hint != null ? (
									<Tooltip type="description">
										<TooltipTrigger render={link} />
										<TooltipContent>{hint}</TooltipContent>
									</Tooltip>
								) : (
									(link ?? body)
								)}
							</li>
						);
					})}
				</ul>
			)}
			{children}
		</div>
	);
}

/** A second, quieter line: kinds of work, destinations, what started a run. */
export function ReadingNotes({
	parts,
	workspaceSlug,
}: {
	parts: readonly ReadingPart[];
	workspaceSlug: string;
}) {
	if (parts.length === 0) {
		return null;
	}
	return (
		<ul className="flex flex-wrap gap-x-3 gap-y-0.5 text-xs text-muted-foreground">
			{parts.map(({ key, value, label, icon: Icon, target }) => {
				const body = (
					<>
						{Icon && <Icon aria-hidden className="size-3.5 shrink-0" />}
						{value} {label}
					</>
				);
				return (
					<li key={key} className="inline-flex items-center gap-1">
						{target ? (
							<InlineLink
								tone="muted"
								render={<ReviewListLink workspaceSlug={workspaceSlug} destination={target} />}
							>
								<span className="inline-flex items-center gap-1">{body}</span>
							</InlineLink>
						) : (
							body
						)}
					</li>
				);
			})}
		</ul>
	);
}

interface LaneChange {
	up: boolean;
	/** The size of the change, without its sign. */
	text: string;
	words: string;
}

export function changeOf(
	now: number,
	before: number | undefined,
	previousName: string,
	format: (value: number) => string = formatNumber,
): LaneChange | undefined {
	if (before === undefined || before === 0 || format(now) === format(before)) {
		return undefined;
	}
	const text = format(Math.abs(now - before));
	return {
		up: now > before,
		text,
		words: `${text} ${now > before ? "more" : "less"} than ${previousName}`,
	};
}
