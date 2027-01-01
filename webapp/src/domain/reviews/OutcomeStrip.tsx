import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import {
	type BadgeVariant,
	type StatusDef,
	statusToneClass,
} from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import { sumText } from "@/lib/small-counts";

export interface OutcomeStripSlot {
	key: string;
	def: StatusDef;
	label?: string;
	count: number;
	missing?: number;
	link?: ReactElement;
}

interface OutcomeLegendProps {
	slots: readonly OutcomeStripSlot[];
	label: string;
	quiet?: boolean;
	className?: string;
}

const fill: Record<BadgeVariant, string> = {
	default: "bg-foreground",
	// An open question is the quiet badge, but in a bar it must differ from "does not apply".
	secondary: "bg-foreground",
	destructive: "bg-destructive",
	outline: "bg-border",
	success: "bg-success",
	warning: "bg-warning",
};

export function OutcomeLegend({ slots, label, quiet, className }: OutcomeLegendProps) {
	const shown = slots.filter(({ count, missing }) => count > 0 || (missing ?? 0) > 0);
	if (shown.length === 0) {
		return null;
	}
	return (
		<ul
			aria-label={label}
			className={cn(
				"flex flex-wrap gap-x-4 gap-y-1 text-sm text-muted-foreground [&_svg]:size-3.5",
				className,
			)}
		>
			{shown.map(({ key, def, label: slotLabel, count, missing = 0, link }) => {
				const Icon = def.icon;
				const name = slotLabel ?? def.label.toLowerCase();
				const amount = sumText({ count, missing });
				const unnumbered = count === 0 && missing > 0;
				const text = unnumbered ? (
					`${name}: ${amount}`
				) : (
					<>
						<span className="font-semibold text-foreground tabular-nums">{amount}</span> {name}
					</>
				);
				return (
					<li key={key} className="inline-flex items-center gap-1.5">
						<Icon
							aria-hidden
							className={cn(
								"shrink-0",
								quiet === true ? "text-muted-foreground" : statusToneClass(def.badgeVariant),
							)}
						/>
						{link !== undefined && !unnumbered ? (
							<InlineLink render={link} tone="count">
								{text}
							</InlineLink>
						) : (
							<span>{text}</span>
						)}
					</li>
				);
			})}
		</ul>
	);
}

interface OutcomeStripProps extends Pick<OutcomeLegendProps, "slots" | "label"> {
	/** Overlapping marks or rates belong beside the legend and never contribute to the strip. */
	afterLegend?: ReactNode;
}

/**
 * The outcomes of a set of Checks as one bar and a legend with a count for each outcome.
 *
 * **Use it** for Checks by outcome, on a review and on the overview of practice reviews.
 * **Not for** parts that are not statuses, such as changes by kind: use `ShareBar`. Not for one outcome: use `StatusBadge`.
 *
 * Each entry takes its icon, its name and its tone from the status registry. When the server withholds a
 * count, the bar is not drawn, because its widths would be false, and the legend says so in words.
 * `afterLegend` holds marks or rates that overlap with the outcomes and so are not part of the bar.
 */
export function OutcomeStrip({ slots, label, afterLegend }: OutcomeStripProps) {
	const segments = slots.filter(({ count }) => count > 0);
	const canDraw = segments.length > 0 && slots.every(({ missing }) => (missing ?? 0) === 0);
	return (
		<div className="space-y-2">
			{canDraw && (
				<div
					aria-hidden
					className="flex h-2 gap-0.5 overflow-hidden rounded-full border border-border"
				>
					{segments.map(({ key, count, def }) => (
						<span
							key={key}
							data-slot="outcome-segment"
							className={cn("min-w-0 grow-(--outcome-count) basis-0", fill[def.badgeVariant])}
							style={{ "--outcome-count": count }}
						/>
					))}
				</div>
			)}
			{afterLegend === undefined ? (
				<OutcomeLegend slots={slots} label={label} />
			) : (
				<div className="flex flex-wrap items-center gap-x-4 gap-y-1">
					<OutcomeLegend slots={slots} label={label} className="contents" />
					{afterLegend}
				</div>
			)}
		</div>
	);
}
