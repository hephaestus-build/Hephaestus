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
	color?: string;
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
			{shown.map(({ key, def, label: slotLabel, count, missing = 0, link, color }) => {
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
							style={{ "--outcome-color": color }}
							className={cn(
								"shrink-0",
								quiet === true ? "text-muted-foreground" : statusToneClass(def.badgeVariant),
								quiet !== true && color !== undefined && "text-(--outcome-color)",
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

/** Proportions of the exact counts, with a named legend that also works when a count is withheld. */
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
					{segments.map(({ key, count, def, color }) => (
						<span
							key={key}
							data-slot="outcome-segment"
							className={cn(
								"min-w-0 grow-(--outcome-count) basis-0",
								color === undefined ? fill[def.badgeVariant] : "bg-(--outcome-color)",
							)}
							style={{ "--outcome-count": count, "--outcome-color": color }}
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
