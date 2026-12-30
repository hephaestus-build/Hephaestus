import { formatDate, formatDateTime, formatTime, timeAgo } from "@/lib/dates";

export function relativeTime(at: Date, now: number) {
	const label = timeAgo(at, now);
	if (label === "less than a minute ago") {
		return "just now";
	}
	return label.replace(/^about /u, "").replace(/minute/u, "min");
}

/** Supply the clock so that adjacent rows describe the same instant. */
export function Timestamp({
	at,
	now,
	format = "short",
}: {
	at: Date;
	now: number;
	format?: "short" | "long" | "absolute";
}) {
	let label = relativeTime(at, now);
	if (format === "absolute") {
		label = `${formatDate(at)}, ${formatTime(at)}`;
	}
	if (format === "long") {
		label = timeAgo(at, now);
	}
	return (
		<time dateTime={at.toISOString()} title={formatDateTime(at)}>
			{label}
		</time>
	);
}
