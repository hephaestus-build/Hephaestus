import { format } from "date-fns";
import { formatDate, formatTime, timeAgo } from "@/lib/dates";
import { messageState } from "./states";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

/** Supply the clock to show how long ago a message was sent. The exact minute stays on hover. */
export function Timestamp({ time, now }: { time: string | Date; now?: number }) {
	return (
		<small className={p.stamp} dir="ltr">
			{typeof time === "string" ? (
				time
			) : (
				<time dateTime={time.toISOString()} title={`${formatDate(time)}, ${formatTime(time)}`}>
					{now === undefined ? threadTime(time) : timeAgo(time, now)}
				</time>
			)}
		</small>
	);
}
export function threadTime(at: Date) {
	return `${format(at, "MMM do")} at ${formatTime(at).toUpperCase()}`;
}
export function Edited() {
	return <small className={s.edited}> ({messageState.edited.label})</small>;
}
