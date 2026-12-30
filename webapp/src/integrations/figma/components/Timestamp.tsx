import { cn } from "cn";
import { formatDate, formatTime, formatDateTime } from "@/lib/dates";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function Timestamp({ at }: { at: Date }) {
	return (
		<time title={formatDateTime(at)} dateTime={at.toISOString()} className={cn(s.root, s.subtitle)}>
			{formatDate(at)}, {formatTime(at)}
		</time>
	);
}
