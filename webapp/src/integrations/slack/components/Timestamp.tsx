import { format } from "date-fns";
import { formatTime, formatDateTime } from "@/lib/dates";
import { messageState } from "./states";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export function Timestamp({ time }: { time: string | Date }) {
	return (
		<small className={p.stamp} dir="ltr">
			{typeof time === "string" ? (
				time
			) : (
				<time dateTime={time.toISOString()} title={formatDateTime(time)}>
					{threadTime(time)}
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
