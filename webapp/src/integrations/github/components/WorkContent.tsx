import { adapter } from "@/integrations/github/artwork";
import { ScmContent, type ScmDetail } from "@/integrations/items/ScmContent";
import { GitHubIdentity } from "./Identity";
import { GitHubBranch } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";

export interface WorkContentProps {
	detail: ScmDetail;
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { checks, reviewDecision } = detail.work;
	const rollup = checks && adapter.state("scm.check_rollup", checks);
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	return (
		<ScmContent
			detail={detail}
			level={level}
			renderAuthor={({ login, title }) => (
				<GitHubIdentity actor={{ kind: "person", login, name: title }} />
			)}
			renderBranch={(name) => <GitHubBranch name={name} />}
			renderLabel={(label) => <RepositoryLabel label={label} />}
			checks={rollup && <State state={rollup} />}
			review={decision && <State state={decision} />}
		/>
	);
}
