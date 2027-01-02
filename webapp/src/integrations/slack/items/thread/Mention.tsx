import { cn } from "cn";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export function Mention({
	text,
	kind = "mention",
}: {
	text: string;
	kind?: "mention" | "attention" | "ambiguous";
}) {
	if (kind === "ambiguous") {
		return (
			<bdi className={cn(s.root, p.uncertain)}>
				<span>{text}</span>
				<span aria-hidden>?</span>
				<span className="sr-only"> Multiple matches</span>
			</bdi>
		);
	}
	return <bdi className={cn(s.root, s[kind])}>{text}</bdi>;
}
