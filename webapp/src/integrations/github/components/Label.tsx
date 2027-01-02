import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export type LabelTone =
	| "default"
	| "primary"
	| "secondary"
	| "accent"
	| "success"
	| "attention"
	| "danger"
	| "done";
/** A Primer Label describes a role, attribute or requirement. Repository labels carry their own color. */
export function Label({
	text,
	tone = "default",
	size = "small",
}: {
	text: string;
	tone?: LabelTone;
	size?: "small" | "large";
}) {
	return (
		<span className={cn(s.base, s.pill, p.label)} data-tone={tone} data-size={size}>
			<bdi>{text}</bdi>
		</span>
	);
}
