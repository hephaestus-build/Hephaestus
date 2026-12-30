import { asDate, formatDate, formatTime } from "@/lib/dates";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

/** An excerpt with no clock uses the date supplied by its source. */
export function Timestamp({ at, age }: { at?: Date; age?: string }) {
	const date = asDate(at);
	if (!date) {
		return age === undefined ? null : <span className={css.subtle}>{age}</span>;
	}
	const text = `${formatDate(date)}, ${formatTime(date)}`;
	return (
		<time className={css.subtle} dateTime={date.toISOString()} title={text}>
			{age ?? text}
		</time>
	);
}
