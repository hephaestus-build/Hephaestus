import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import { GitLabAvatar, type Actor } from "./Identity";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function AvatarStack({
	actors,
	label,
	limit = 3,
}: {
	actors: readonly Actor[];
	label: string;
	limit?: number;
}) {
	const shown = actors.slice(0, Math.max(1, limit));
	const extra = actors.length - shown.length;
	if (shown.length === 0) {
		return null;
	}
	return (
		<span role="group" aria-label={label} className={cn(css.base, parts.row)}>
			{shown.map((actor) => (
				<GitLabAvatar key={actor.handle} actor={actor} />
			))}
			{extra > 0 && (
				<span className={parts.more}>
					+{formatNumber(extra)}
					<span className="sr-only">
						{actors
							.slice(shown.length)
							.map((actor) => actor.name)
							.join(", ")}
					</span>
				</span>
			)}
		</span>
	);
}
