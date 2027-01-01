import { useNow } from "@/lib/hooks/use-now";
import { asDate, formatDate, formatTime, timeAgo } from "@/lib/dates";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

function absolute(date: Date) {
	return `${formatDate(date)}, ${formatTime(date)}`;
}

/** An excerpt with no clock uses the date supplied by its source. */
export function Timestamp({ at, age }: { at?: Date; age?: string }) {
	const date = asDate(at);
	if (!date) {
		return age === undefined ? null : <span className={css.subtle}>{age}</span>;
	}
	const text = absolute(date);
	return (
		<time className={css.subtle} dateTime={date.toISOString()} title={text}>
			{age ?? text}
		</time>
	);
}

/** The age of a moment in the text around it. The date and the time to the minute show on hover. */
export function Age({ at }: { at?: Date }) {
	const now = useNow();
	const date = asDate(at);
	if (!date) {
		return null;
	}
	return (
		<time dateTime={date.toISOString()} title={absolute(date)}>
			{timeAgo(date, now)}
		</time>
	);
}
