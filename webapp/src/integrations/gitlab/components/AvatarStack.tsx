import { cn } from "cn";
import type { NativeState } from "@/domain/integrations/contract/define-integration";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { formatNumber } from "@/lib/numbers";
import { GitLabAvatar, type Actor } from "./Identity";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function AvatarStack({
	actors,
	label,
	limit = 3,
	standing,
}: {
	actors: readonly Actor[];
	label: string;
	limit?: number;
	/**
	 * Where each one stands, such as the verdict of a reviewer. The faces then stand apart, so
	 * that each mark belongs to one face.
	 */
	standing?: (actor: Actor) => NativeState | undefined;
}) {
	const shown = actors.slice(0, Math.max(1, limit));
	const extra = actors.length - shown.length;
	if (shown.length === 0) {
		return null;
	}
	function words(actor: Actor) {
		const status = standing?.(actor);
		return status ? `${actor.name}: ${status.label}` : actor.name;
	}
	return (
		<span
			role="group"
			aria-label={label}
			className={cn(css.base, standing ? "inline-flex flex-wrap items-center gap-2.5" : parts.row)}
		>
			{shown.map((actor) => {
				const status = standing?.(actor);
				if (!status) {
					return <GitLabAvatar key={actor.handle} actor={actor} />;
				}
				return (
					<span
						key={actor.handle}
						role="img"
						aria-label={words(actor)}
						title={words(actor)}
						className="relative inline-flex"
					>
						<GitLabAvatar actor={actor} />
						<span className="absolute -end-1.5 -bottom-1 inline-flex rounded-full bg-(--gl-bg)">
							<status.icon size={glSize.micro} className={status.ink} aria-hidden />
						</span>
					</span>
				);
			})}
			{extra > 0 && (
				<span className={parts.more}>
					+{formatNumber(extra)}
					<span className="sr-only">
						{actors
							.slice(shown.length)
							.map((actor) => words(actor))
							.join(", ")}
					</span>
				</span>
			)}
		</span>
	);
}
