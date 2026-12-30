import { adapter } from "@/integrations/gitlab/artwork";
import { QuestionO } from "@/integrations/gitlab/foundations/glyphs";
import { ScmContent, type ScmDetail } from "@/integrations/items/ScmContent";
import { hasText } from "@/lib/text";
import { Badge } from "./Badge";
import { GitLabIdentity } from "./Identity";
import { Label as GitLabLabel } from "./Label";
import { GitLabReference } from "./Reference";
import { state } from "./states";

export interface WorkContentProps {
	detail: ScmDetail & { pipelineStatus?: string };
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { checks, reviewDecision } = detail.work;
	let pipeline = checks && adapter.state("scm.check_rollup", checks);
	if (hasText(detail.pipelineStatus)) {
		const status = adapter.state("scm.pipeline", detail.pipelineStatus);
		pipeline = status
			? { ...status, label: `Pipeline ${status.label.toLowerCase()}` }
			: state("Pipeline status unknown", QuestionO);
	}
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	return (
		<ScmContent
			detail={detail}
			level={level}
			renderAuthor={({ id, login, title }) => (
				<GitLabIdentity register="compact" actor={{ id, name: title ?? login, handle: login }} />
			)}
			renderBranch={(name) => (
				<GitLabReference value={{ kind: "branch", name }} register="compact" />
			)}
			renderLabel={(label) => <GitLabLabel label={label} register="compact" />}
			checks={pipeline && <Badge value={pipeline} register="native" />}
			review={decision && <Badge value={decision} register="native" />}
		/>
	);
}
