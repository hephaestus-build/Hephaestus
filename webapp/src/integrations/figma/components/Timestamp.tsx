import { cn } from "cn";
import { formatDate, formatTime, timeAgo } from "@/lib/dates";
import s from "@/integrations/figma/foundations/tokens.module.css";

/** Supply the clock to show how long ago it was. The exact minute stays on hover. */
export function Timestamp({ at, now }: { at: Date; now?: number }) {
	const exact = `${formatDate(at)}, ${formatTime(at)}`;
	return (
		<time title={exact} dateTime={at.toISOString()} className={cn(s.root, s.subtitle)}>
			{now === undefined ? exact : timeAgo(at, now)}
		</time>
	);
}
