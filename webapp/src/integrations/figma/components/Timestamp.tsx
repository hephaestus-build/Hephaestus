import { cn } from "cn";
import { formatDateTime } from "@/lib/dates";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function Timestamp({ at }: { at: Date }) {
	return (
		<time dateTime={at.toISOString()} className={cn(s.root, s.subtitle)}>
			{formatDateTime(at)}
		</time>
	);
}
