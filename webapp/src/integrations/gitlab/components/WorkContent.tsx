import { cn } from "cn";
import type { ReactNode } from "react";
import type { GitLabDetail } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { useNow } from "@/hooks/use-now";
import { adapter } from "@/integrations/gitlab/artwork";
import { GitLabDiffStat } from "@/integrations/gitlab/items/pull-request/DiffStat";
import { GitLabReviewers } from "@/integrations/gitlab/items/pull-request/Review";
import { GitLabTestReport } from "@/integrations/gitlab/items/pull-request/TestReport";
import { AccountRef } from "@/integrations/items/AccountRef";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { timeAgo } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { formatNumber } from "@/lib/numbers";
import { noteActor } from "./actor";
import { Badge } from "./Badge";
import { GitLabDiff } from "./Diff";
import { GitLabAvatar, GitLabIdentity } from "./Identity";
import { Label as GitLabLabel } from "./Label";
import { GitLabNote } from "./Note";
import { GitLabReference } from "./Reference";
import { sidebarParts } from "./work-sidebar";
import { PipelineJobs, pipelineStatus } from "./WorkPipeline";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface WorkContentProps {
	detail: GitLabDetail;
	level: 2 | 3;
	afterSummary?: ReactNode;
}

export function WorkContent({ detail, level, afterSummary }: WorkContentProps) {
	const now = useNow();
	const { reviewDecision, type } = detail.work;
	const { changedFiles, additions, deletions, pipelineUrl } = detail;
	const hasChanges =
		type === "PULL_REQUEST" &&
		(changedFiles !== undefined || additions !== undefined || deletions !== undefined);
	const pipeline = pipelineStatus(detail);
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	return (
		<ScmContent
			detail={detail}
			renderComment={({ author, body, createdAt, url }) => (
				<GitLabNote
					register="native"
					note={{
						author: noteActor(author),
						at: createdAt,
						age: timeAgo(createdAt, now),
						timeUrl: url,
						text: body,
					}}
				/>
			)}
			afterSummary={afterSummary}
			level={level}
			renderAuthor={({ id, login, title, avatarUrl, url }) => {
				const actor = {
					id,
					name: title ?? login,
					handle: login,
					avatarUrl: address(avatarUrl)?.href,
				};
				return address(url) ? (
					<ProviderLink href={url}>
						<GitLabIdentity register="compact" actor={actor} />
					</ProviderLink>
				) : (
					<>
						<GitLabAvatar actor={actor} />
						<AccountRef provider={adapter.provider} name={actor.name} login={login} />
					</>
				);
			}}
			renderBranch={(name) => (
				<GitLabReference value={{ kind: "branch", name }} register="compact" />
			)}
			renderDiff={(diff) => <GitLabDiff diff={diff} register="native" />}
			renderDiffStat={(file) => (
				<GitLabDiffStat additions={file.additions} deletions={file.deletions} />
			)}
			checks={
				pipeline && (
					<ProviderLink href={pipelineUrl}>
						<Badge value={pipeline} register="native" />
					</ProviderLink>
				)
			}
			review={decision && <Badge value={decision} register="native" />}
		>
			{hasChanges ? (
				<div className={cn(css.base, css.row)}>
					<b>Changes</b>
					{changedFiles !== undefined && (
						<span>
							{formatNumber(changedFiles)} {changedFiles === 1 ? "file" : "files"}
						</span>
					)}
					<GitLabDiffStat additions={additions} deletions={deletions} />
				</div>
			) : null}
		</ScmContent>
	);
}

/** Reviewers, labels, and the pipeline with its jobs and tests, beside the merge request. */
export function WorkSidebar({ detail, level }: Pick<WorkContentProps, "detail" | "level">) {
	const { reviewers, labels, jobs, latestCommit, report } = sidebarParts(detail);
	const { headSha, commitUrl } = detail;
	const pipeline = jobs !== undefined || latestCommit !== undefined || report !== undefined;
	if (reviewers.length === 0 && labels.length === 0 && !pipeline) {
		return null;
	}
	const Title = `h${level}` as const;
	return (
		<div data-agent-hidden className={cn(css.base, css.sidebar)}>
			{reviewers.length > 0 && (
				<GitLabReviewers
					register="compact"
					level={level}
					reviewers={reviewers.map(({ id, login, reference, verdict }) => {
						const name = reference.title ?? login;
						return {
							actor: { id, handle: login, name, avatarUrl: address(reference.avatarUrl)?.href },
							verdict,
							label: address(reference.url) ? (
								<ProviderLink href={reference.url}>{name}</ProviderLink>
							) : (
								<AccountRef provider={reference.origin.provider} name={name} login={login} />
							),
						};
					})}
				/>
			)}
			{labels.length > 0 && (
				<div className={css.stack}>
					<Title className={css.strong}>Labels</Title>
					<div className={css.row}>
						{labels.map(({ id, ...label }) => (
							<GitLabLabel key={id} label={label} register="compact" />
						))}
					</div>
				</div>
			)}
			{pipeline && (
				<div className={css.stack}>
					<Title className={css.strong}>Pipeline</Title>
					{latestCommit !== undefined && (
						<div className={css.row}>
							Latest commit
							<ProviderLink href={commitUrl}>
								<GitLabReference
									value={{ kind: "commit", sha: latestCommit.slice(0, 8) }}
									register="compact"
								/>
							</ProviderLink>
							<CopyButton value={latestCommit} aria-label="Copy commit hash" />
						</div>
					)}
					{jobs && (
						<PipelineJobs
							checkRuns={jobs}
							commitUrl={headSha === jobs.sha ? commitUrl : undefined}
						/>
					)}
					{report && <GitLabTestReport report={report} register="compact" />}
				</div>
			)}
		</div>
	);
}
