import { cn } from "cn";
import type { ReactNode } from "react";
import type { GitLabDetail, ProviderReference } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { useNow } from "@/hooks/use-now";
import { adapter } from "@/integrations/gitlab/artwork";
import { QuestionO } from "@/integrations/gitlab/foundations/glyphs";
import { GitLabDiffStat } from "@/integrations/gitlab/items/pull-request/DiffStat";
import { GitLabReviewers } from "@/integrations/gitlab/items/pull-request/Review";
import { GitLabTestReport } from "@/integrations/gitlab/items/pull-request/TestReport";
import { AccountRef } from "@/integrations/items/AccountRef";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { ScmContent } from "@/integrations/items/ScmContent";
import { asDate, durationBetween, timeAgo } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference, isRemovedReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { actorFor } from "./actor";
import { Badge } from "./Badge";
import { GitLabDiff } from "./Diff";
import { type Actor, GitLabAvatar, GitLabIdentity } from "./Identity";
import { Label as GitLabLabel } from "./Label";
import { GitLabNote } from "./Note";
import { GitLabReference } from "./Reference";
import { state } from "./states";
import { Timestamp } from "./Timestamp";
import { sidebarParts } from "./work-sidebar";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface WorkContentProps {
	detail: GitLabDetail;
	level: 2 | 3;
	afterSummary?: ReactNode;
}

/** A note keeps its place in the thread when the tool no longer names who wrote it. */
function noteAuthor(person: ProviderReference | undefined): Actor {
	const known = actorFor(person);
	if (known) {
		return known;
	}
	if (isAvailableReference(person) && hasText(person.title)) {
		return { name: person.title, handle: "", avatarUrl: address(person.avatarUrl)?.href };
	}
	return {
		name: isRemovedReference(person) ? "Removed account" : "Unknown account",
		handle: "",
		type: "unknown",
	};
}

export function WorkContent({ detail, level, afterSummary }: WorkContentProps) {
	const now = useNow();
	const { checks, reviewDecision, type } = detail.work;
	const { changedFiles, additions, deletions, pipelineUrl } = detail;
	const hasChanges =
		type === "PULL_REQUEST" &&
		(changedFiles !== undefined || additions !== undefined || deletions !== undefined);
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
			renderComment={({ author, body, createdAt, url }) => (
				<GitLabNote
					register="native"
					note={{
						author: noteAuthor(author),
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

function PipelineJobs({
	checkRuns,
	commitUrl,
}: {
	checkRuns: NonNullable<GitLabDetail["checkRuns"]>;
	commitUrl?: string;
}) {
	const now = useNow();
	const stages = new Map<string, typeof checkRuns.runs>();
	for (const job of checkRuns.runs) {
		const stage = job.group ?? "";
		const jobs = stages.get(stage) ?? [];
		jobs.push(job);
		stages.set(stage, jobs);
	}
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
					Checked <Timestamp at={checkRuns.observedAt} age={timeAgo(checkRuns.observedAt, now)} />
				</span>
			</div>
			{!checkRuns.complete && <p className={css.inset}>The job list is incomplete.</p>}
			{checkRuns.complete && checkRuns.runs.length === 0 && (
				<p className={css.inset}>No jobs for this commit.</p>
			)}
			{checkRuns.runs.length > 0 && (
				<div className={css.graph}>
					{Array.from(stages, ([stage, jobs]) => (
						<div key={stage} className={css.stage}>
							{hasText(stage) && (
								<b>
									<bdi>{stage}</bdi>
								</b>
							)}
							<ul
								className="w-full min-w-0"
								aria-label={hasText(stage) ? `${stage} jobs` : "Pipeline jobs"}
							>
								{jobs.map((job, index) => {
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
						</div>
					))}
				</div>
			)}
		</div>
	);
}
