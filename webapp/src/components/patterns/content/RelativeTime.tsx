import { format, formatDistance } from "date-fns";
import { ClockAlertIcon, TriangleAlertIcon } from "lucide-react";

import { cn } from "cn";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { asDate, timeAgo } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";

/** `unknown` is a timestamp with no known cadence; `never` is no timestamp at all. */
export type FreshnessTone = "never" | "unknown" | "fresh" | "stale" | "veryStale";

/** `fresh` and `unknown` stay muted: only an adverse judgement earns a colour. */
const FRESHNESS_CLASS: Record<FreshnessTone, string> = {
	never: "text-muted-foreground",
	unknown: "text-muted-foreground",
	fresh: "text-muted-foreground",
	stale: "text-warning",
	veryStale: "text-destructive",
};

const FRESHNESS_LABEL = {
	stale: "Stale",
	veryStale: "Very stale",
} as const;

export interface RelativeTimeProps {
	value?: Date | string | null;
	/** For a time that lies ahead, such as an expiry. Without it, the time never reads as later than now. */
	upcoming?: boolean;
	tone?: FreshnessTone;
	/** Never pass "now" or similar: an absent time must not read as fresh. */
	fallback?: string;
	/** Turn off only inside a hover surface that already states the absolute time. */
	tooltip?: boolean;
	className?: string;
}

/**
 * A time as a distance from now, such as "3 hours ago", with the exact time in a tooltip.
 *
 * **Use it** for each timestamp in a row, a card or a header. Every relative time on a page reads one clock, so they age together.
 * **Not for** a date that a reader compares with a calendar, such as a deadline in a form: write the date with `@/lib/dates`. Not for a length of time: use `Duration`.
 *
 * `tone` colours a time only when it is stale. An absent time shows `fallback`, never "now". Set `upcoming`
 * for a time that lies ahead. Turn `tooltip` off only inside a hover surface that already states the exact time.
 */
export function RelativeTime({
	value,
	upcoming = false,
	tone,
	fallback = "–",
	tooltip = true,
	className,
}: RelativeTimeProps) {
	const currentNow = useNow();
	const date = asDate(value);

	if (!date) {
		return <span className={cn("text-muted-foreground", className)}>{fallback}</span>;
	}

	const toneClass = tone ? FRESHNESS_CLASS[tone] : undefined;
	const text = upcoming
		? formatDistance(date, currentNow, { addSuffix: true })
		: timeAgo(date, currentNow);
	const adverseTone = tone === "stale" || tone === "veryStale" ? tone : undefined;
	const statusLabel = adverseTone ? FRESHNESS_LABEL[adverseTone] : undefined;
	const StatusIcon = adverseTone === "veryStale" ? TriangleAlertIcon : ClockAlertIcon;
	const reading = (
		<span className={cn("inline-flex items-center gap-1", toneClass, className)}>
			{adverseTone && <StatusIcon className="size-3.5 shrink-0" aria-hidden />}
			<span>{text}</span>
			{statusLabel && <span className="sr-only">, {statusLabel}</span>}
		</span>
	);

	if (!tooltip) {
		return reading;
	}

	return (
		<Tooltip>
			<TooltipTrigger className={cn("cursor-help underline decoration-dotted underline-offset-4")}>
				{reading}
			</TooltipTrigger>
			<TooltipContent>
				{statusLabel && <>{statusLabel} · </>}
				<span className="tabular-nums">{format(date, "d MMM yyyy, HH:mm:ss")}</span>
			</TooltipContent>
		</Tooltip>
	);
}
