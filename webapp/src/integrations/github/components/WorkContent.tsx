import type { GitHubDetail } from "@/api/types.gen";
import { adapter } from "@/integrations/github/artwork";
import {
	GitHubReviewers,
	type GitHubReviewer,
} from "@/integrations/github/items/pull-request/MergeBox";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { GitHubIdentity } from "./Identity";
import { GitHubBranch } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";

export interface WorkContentProps {
	detail: GitHubDetail;
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { checks, reviewDecision, reviewers, type } = detail.work;
	const people =
		type === "PULL_REQUEST"
			? reviewers?.flatMap<GitHubReviewer>(({ user, state }) => {
					const { reference, login } = user;
					return isAvailableReference(reference)
						? {
								actor: {
									kind: "person",
									login,
									name: reference.title,
									avatar: address(reference.avatarUrl)?.href,
								},
								href: reference.url,
								state,
							}
						: [];
				})
			: undefined;
	const rollup = checks && adapter.state("scm.check_rollup", checks);
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	return (
		<ScmContent
			detail={detail}
			level={level}
			renderAuthor={({ login, title, avatarUrl, url }) => (
				<ProviderLink href={url}>
					<GitHubIdentity
						actor={{ kind: "person", login, name: title, avatar: address(avatarUrl)?.href }}
					/>
				</ProviderLink>
			)}
			renderBranch={(name) => <GitHubBranch name={name} />}
			renderLabel={(label) => <RepositoryLabel label={label} />}
			checks={rollup && <State state={rollup} />}
			review={decision && <State state={decision} />}
		>
			{people && people.length > 0 ? <GitHubReviewers people={people} /> : null}
		</ScmContent>
	);
}
