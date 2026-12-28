import { useId } from "react";
/**
 * Each bucket's count and the rest of the way to the top of the scale, stacked so every bucket
 * draws a full-height track — Recharts draws nothing, not even a background, for a zero.
 */
export function trackRows(
	rows: readonly { start: number; count: number | null }[],
): { start: number; count: number; rest: number; withheld: boolean }[] {
	const top = Math.max(1, ...rows.map((row) => row.count ?? 0));
	return rows.map(({ start, count }) =>
		// A withheld bucket draws no track, so it reads as a gap and never as zero.
		count === null
			? { start, count: 0, rest: 0, withheld: true }
			: { start, count, rest: top - count, withheld: false },
	);
}

/** Round only the top of a column. Shared by the summary and detail charts. */
export const BAR_RADIUS: [number, number, number, number] = [4, 4, 0, 0];

/** The widest a column gets: past it, the band's leftover is air, not ink. */
export const MAX_BAR_SIZE = 24;

interface BarTooltipProps {
	/** Injected by Recharts. */
	active?: boolean;
	/** Injected by Recharts: the hovered bucket's values, and its row. */
	payload?: readonly { value?: unknown; payload?: unknown }[];
	/** Injected by Recharts: the hovered bucket's start, in milliseconds. */
	label?: unknown;
	/** What the number counts: "Merged", "Approved". */
	name: string;
	/** The bucket as the tooltip names it. */
	bucketLabel: (start: Date) => string;
	/** What stands for the number of a bucket whose row is marked withheld. */
	withheldLabel?: string;
}

/**
 * One bar's tooltip, value first — the reader already knows which series they pointed at and wants
 * the number — then what it counts and when.
 */
export function BarTooltip({
	active,
	payload,
	label,
	name,
	bucketLabel,
	withheldLabel,
}: BarTooltipProps) {
	const row: unknown = payload?.[0]?.payload;
	const withheld = typeof row === "object" && row !== null && Reflect.get(row, "withheld") === true;
	const value = withheld ? withheldLabel : payload?.[0]?.value;
	if (
		active !== true ||
		(typeof value !== "number" && typeof value !== "string") ||
		typeof label !== "number"
	) {
		return null;
	}
	return (
		<div className="grid gap-0.5 rounded-lg border bg-background px-2.5 py-1.5 text-xs shadow-lg">
			<span className="text-sm font-semibold text-foreground tabular-nums">{value}</span>
			<span className="text-muted-foreground">
				{name} · {bucketLabel(new Date(label))}
			</span>
		</div>
	);
}

/** The first bucket with the most, or none when nothing happened: where the peak label goes. */
export function peakIndex(values: readonly number[]): number | undefined {
	const peak = Math.max(0, ...values);
	return peak === 0 ? undefined : values.indexOf(peak);
}

/** Provide a second cue for chart areas distinguished by colour. */
export function Hatch() {
	const id = useId();
	return (
		<svg aria-hidden className="absolute inset-0 size-full" preserveAspectRatio="none">
			<defs>
				<pattern
					id={id}
					width="6"
					height="6"
					patternUnits="userSpaceOnUse"
					patternTransform="rotate(45)"
				>
					<line x1="0" y1="0" x2="0" y2="6" stroke="currentColor" strokeWidth="1" />
				</pattern>
			</defs>
			<rect width="100%" height="100%" fill={`url(#${id})`} />
		</svg>
	);
}
