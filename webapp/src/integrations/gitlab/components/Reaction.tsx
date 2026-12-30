import { cn } from "cn";
import { ThumbUp, ThumbDown } from "@/integrations/gitlab/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export interface Reaction {
	name: string;
	count: number;
	reacted?: boolean;
}
export function GitLabReaction({ reaction }: { reaction: Reaction }) {
	const { name, count, reacted } = reaction;
	return (
		<span className={cn(css.base, parts.reaction)} data-reacted={reacted}>
			{name === "thumbsup" && <ThumbUp />}
			{name === "thumbsdown" && <ThumbDown />}
			{name !== "thumbsup" && name !== "thumbsdown" && name}
			{(name === "thumbsup" || name === "thumbsdown") && (
				<span className="sr-only">{name === "thumbsup" ? "Thumbs up" : "Thumbs down"}</span>
			)}
			{formatNumber(count)}
			{reacted === true && <span className="sr-only"> including you</span>}
		</span>
	);
}
