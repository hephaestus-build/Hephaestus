import { cn } from "cn";
import type { GitLabDetail } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { adapter } from "@/integrations/gitlab/artwork";
import { QuestionO } from "@/integrations/gitlab/foundations/glyphs";
import { GitLabDiffStat } from "@/integrations/gitlab/items/pull-request/DiffStat";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { asDate, durationBetween } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { Badge } from "./Badge";
import { GitLabDiff } from "./Diff";
import { GitLabIdentity } from "./Identity";
import { Label as GitLabLabel } from "./Label";
import { GitLabReference } from "./Reference";
import { state } from "./states";
import { Timestamp } from "./Timestamp";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface WorkContentProps {
	detail: GitLabDetail;
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { checks, reviewDecision } = detail.work;
	const { checkRuns, changedFiles, additions, deletions, pipelineUrl, headSha, commitUrl } = detail;
	const showHead = hasText(headSha) && headSha !== checkRuns?.sha;
	const hasChanges =
		changedFiles !== undefined || additions !== undefined || deletions !== undefined;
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
			renderAuthor={({ id, login, title, avatarUrl, url }) => (
				<ProviderLink href={url}>
					<GitLabIdentity
						register="compact"
						actor={{ id, name: title ?? login, handle: login, avatarUrl: address(avatarUrl)?.href }}
					/>
				</ProviderLink>
			)}
			renderBranch={(name) => (
				<GitLabReference value={{ kind: "branch", name }} register="compact" />
			)}
			renderDiff={(diff) => <GitLabDiff diff={diff} register="native" />}
			renderDiffStat={(file) => (
				<GitLabDiffStat additions={file.additions} deletions={file.deletions} />
			)}
			renderLabel={(label) => <GitLabLabel label={label} register="compact" />}
			checks={
				pipeline && (
					<ProviderLink href={pipelineUrl}>
						<Badge value={pipeline} register="native" />
					</ProviderLink>
				)
			}
			review={decision && <Badge value={decision} register="native" />}
		>
			{detail.work.type === "PULL_REQUEST" && (hasChanges || checkRuns || showHead) ? (
				<div className={cn(css.base, css.stack)}>
					{hasChanges && (
						<div className={css.row}>
							<b>Changes</b>
							{changedFiles !== undefined && (
								<span>
									{formatNumber(changedFiles)} {changedFiles === 1 ? "file" : "files"}
								</span>
							)}
							<GitLabDiffStat additions={additions} deletions={deletions} />
						</div>
					)}
					{showHead && (
						<div className={css.row}>
							<b>Latest commit</b>
							<ProviderLink href={commitUrl}>
								<GitLabReference
									value={{ kind: "commit", sha: headSha.slice(0, 8) }}
									register="compact"
								/>
							</ProviderLink>
							<CopyButton value={headSha} aria-label="Copy commit hash" />
						</div>
					)}
					{checkRuns && (
						<PipelineJobs
							checkRuns={checkRuns}
							commitUrl={headSha === checkRuns.sha ? commitUrl : undefined}
						/>
					)}
				</div>
			) : null}
		</ScmContent>
	);
}

function PipelineJobs({
	checkRuns,
	commitUrl,
}: {
	checkRuns: NonNullable<GitLabDetail["checkRuns"]>;
	commitUrl?: string;
}) {
	return (
		<div className={cn(css.panel, css.dense)}>
			<div className={css.bar}>
				<b>Jobs</b>
				<ProviderLink href={commitUrl}>
					<GitLabReference
						value={{ kind: "commit", sha: checkRuns.sha.slice(0, 8) }}
						register="compact"
					/>
				</ProviderLink>
				<CopyButton value={checkRuns.sha} aria-label="Copy checked commit hash" />
				<span className={css.subtle}>
					Checked <Timestamp at={checkRuns.observedAt} />
				</span>
			</div>
			{!checkRuns.complete && <p className={css.inset}>The job list is incomplete.</p>}
			{checkRuns.complete && checkRuns.runs.length === 0 && (
				<p className={css.inset}>No jobs for this commit.</p>
			)}
			{checkRuns.runs.length > 0 && (
				<ul aria-label="Pipeline jobs" className={css.inset}>
					{checkRuns.runs.map((job, index) => {
						const status =
							adapter.state("scm.job", job.state) ?? state("Job status unknown", QuestionO);
						const start = asDate(job.startedAt);
						const end = asDate(job.finishedAt);
						return (
							<li
								key={JSON.stringify([job.group, job.name, index])}
								className={cn(css.job, "w-full")}
							>
								<Badge value={status} register="compact" />
								<span className={cn(css.grow, css.row)}>
									{hasText(job.group) && <bdi className={css.subtle}>{job.group}</bdi>}
									<ProviderLink href={job.url}>
										<bdi>{job.name}</bdi>
									</ProviderLink>
								</span>
								{job.finished && start && end && end >= start && (
									<span className={css.subtle}>{durationBetween(start, end)}</span>
								)}
							</li>
						);
					})}
				</ul>
			)}
		</div>
	);
}
