import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export function Counter({
	count,
	kind = "mentions",
}: {
	count: number;
	kind?: "mentions" | "unread";
}) {
	if (!Number.isSafeInteger(count) || count <= 0) {
		return null;
	}
	const label = count === 1 ? " mention" : " mentions";
	return (
		<span className={cn(s.root, p.count)} data-tone={kind}>
			{formatNumber(count)}
			<span className="sr-only">{kind === "unread" ? " unread" : label}</span>
		</span>
	);
}
