import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";

export interface SharePart {
	key: string;
	label: string;
	value: number;
	/** A token class for the segment and its key: `bg-chart-3`. The order of the parts fixes it. */
	fill: string;
	icon?: ReactNode;
}

export interface ShareBarProps {
	parts: readonly SharePart[];
	/** What the whole bar is, for a reader who cannot see it: "Merged changes by review". */
	label: string;
	/** Where a part leads. Without one the part is plain text. */
	partLink?: (part: SharePart) => ReactElement | undefined;
	/** Write each part as a share of the whole instead of its count. */
	asShare?: boolean;
	className?: string;
}

/**
 * How one whole divides into a few parts: one bar, and under it each part by name with its number.
 *
 * **Use it** for up to five parts that add up to the whole, such as merged changes by review.
 * **Not for** more than five parts: use a table. Not for the outcomes of checks, which have a status each: use `OutcomeStrip`. Not for one value against a limit: use `Meter`.
 *
 * The width of a segment is its value. An empty part keeps its name with a zero and draws no segment.
 * With `asShare`, a part that exists is never "0%", and a part beside another is never "100%". `partLink`
 * makes each name a link to its items. The bar is a picture and takes no press.
 */
export function ShareBar({ parts, label, partLink, asShare = false, className }: ShareBarProps) {
	let total = 0;
	for (const part of parts) {
		total += part.value;
	}
	const figure = (part: SharePart) => {
		if (!asShare || total === 0) {
			return formatNumber(part.value);
		}
		const share = Math.round((part.value / total) * 100);
		// A part that exists is never "0%", and a part beside another is never the whole.
		if (share === 0 && part.value > 0) {
			return "under 1%";
		}
		return share === 100 && part.value < total ? "over 99%" : `${share}%`;
	};
	return (
		<div className={cn("space-y-2", className)}>
			<div aria-hidden className="flex h-2 gap-0.5 overflow-hidden rounded-full bg-muted">
				{parts
					.filter((part) => part.value > 0)
					.map((part) => (
						<span
							key={part.key}
							className={cn(
								"min-w-1 grow-(--share) basis-0 first:rounded-s-full last:rounded-e-full",
								part.fill,
							)}
							// The width of a segment is its value.
							style={{ "--share": part.value }}
						/>
					))}
			</div>
			<ul aria-label={label} className="flex flex-wrap gap-x-4 gap-y-1 text-xs">
				{parts.map((part) => (
					<li key={part.key} className="flex min-w-0 items-center gap-1.5">
						{part.icon ?? (
							<span aria-hidden className={cn("size-2 shrink-0 rounded-xs", part.fill)} />
						)}
						<InlineLink tone="muted" render={partLink?.(part)}>
							<span className="font-medium text-foreground tabular-nums">{figure(part)}</span>{" "}
							{part.label}
						</InlineLink>
					</li>
				))}
			</ul>
		</div>
	);
}
