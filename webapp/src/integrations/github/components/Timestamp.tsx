import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

const full = new Intl.DateTimeFormat("en-US", {
	timeZone: "UTC",
	month: "short",
	day: "numeric",
	year: "numeric",
	hour: "numeric",
	minute: "2-digit",
	timeZoneName: "short",
});
const date = new Intl.DateTimeFormat("en-US", { timeZone: "UTC", month: "short", day: "numeric" });
const datedYear = new Intl.DateTimeFormat("en-US", {
	timeZone: "UTC",
	month: "short",
	day: "numeric",
	year: "numeric",
});
function elapsed(at: Date, asOf: Date, short: boolean) {
	const delta = asOf.getTime() - at.getTime();
	const day = 86_400_000;
	if (delta < 0 || delta >= 30 * day) {
		const format = at.getUTCFullYear() === asOf.getUTCFullYear() ? date : datedYear;
		return (short ? "" : "on ") + format.format(at);
	}
	function relative(count: number, unit: string, abbreviation: string) {
		if (short) {
			return `${count}${abbreviation}`;
		}
		return `${count} ${unit}${count === 1 ? "" : "s"} ago`;
	}
	// Carry the smaller unit before rounding the next one, as GitHub's relative-time element does.
	const seconds = Math.floor((delta + 100) / 1000);
	if (seconds < 55) {
		return short ? "now" : "just now";
	}
	const minutes = Math.floor((seconds + 5) / 60);
	if (minutes < 55) {
		return relative(minutes, "minute", "m");
	}
	const hours = Math.floor((minutes + 5) / 60);
	if (hours < 21) {
		return relative(hours, "hour", "h");
	}
	const days = Math.max(1, Math.floor(asOf.getTime() / day) - Math.floor(at.getTime() / day));
	if (days === 1 && !short) {
		return "yesterday";
	}
	if (days < 6) {
		return relative(days, "day", "d");
	}
	const weeks = Math.round(days / 7);
	return weeks < 4 ? relative(weeks, "week", "w") : relative(1, "month", "mo");
}
/** Supply the clock with the read. The excerpt must not age while the user reads it. */
export function Timestamp({
	at,
	asOf,
	register = "native",
}: {
	at: Date;
	asOf: Date;
	register?: Register;
}) {
	if (!Number.isFinite(at.getTime()) || !Number.isFinite(asOf.getTime())) {
		return null;
	}
	const exact = full.format(at);
	return (
		<time className={cn(s.base, s.muted, p.time)} dateTime={at.toISOString()} title={exact}>
			{elapsed(at, asOf, register === "compact")}
			<span className="sr-only"> ({exact})</span>
		</time>
	);
}
