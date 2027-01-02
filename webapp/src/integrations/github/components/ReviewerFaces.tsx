import { cn } from "cn";
import { definitionFor } from "@/components/patterns/status/status-def";
import { metrics } from "@/integrations/github/foundations/metrics";
import type { GitHubReviewer } from "@/integrations/github/items/pull-request/MergeBox";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank } from "@/lib/text";
import { GitHubAvatar } from "./Identity";
import { reviewers, unseen } from "./states";
import s from "@/integrations/github/foundations/Primer.module.css";

const MOST = 4;

function standing({ actor, state }: GitHubReviewer) {
	const name = firstNonBlank(actor.name?.trim()) ?? actor.login;
	return `${name}: ${definitionFor(reviewers, state, unseen).label}`;
}

/**
 * The reviewers of a pull request in a row of a list: each face with where its review stands,
 * then how many more. The faces do not overlap, so each mark belongs to one face.
 */
export function ReviewerFaces({ people }: { people: readonly GitHubReviewer[] }) {
	if (people.length === 0) {
		return null;
	}
	const rest = people.slice(MOST).map(standing).join(", ");
	return (
		<span
			role="group"
			aria-label="Reviewers"
			className={cn(s.base, "inline-flex items-center gap-2.5")}
		>
			{people.slice(0, MOST).map((person) => {
				const status = definitionFor(reviewers, person.state, unseen);
				return (
					<span
						key={person.actor.kind + person.actor.login}
						role="img"
						aria-label={standing(person)}
						title={standing(person)}
						className="relative inline-flex"
					>
						<GitHubAvatar actor={person.actor} size={metrics.avatar} />
						<span className="absolute -end-1.5 -bottom-1 inline-flex rounded-full bg-(--gh-canvas)">
							<status.icon size={metrics.small} className={status.ink} aria-hidden />
						</span>
					</span>
				);
			})}
			{rest !== "" && (
				<span className={s.muted} title={rest}>
					+{formatNumber(people.length - MOST)}
					<span className="sr-only"> {rest}</span>
				</span>
			)}
		</span>
	);
}
