import {
	SyncIcon,
	GitMergeQueueIcon,
	GitBranchIcon,
	WorkflowIcon,
	RocketIcon,
	ClockIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { ReviewDecision, ReviewerState } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OutboundMark } from "@/components/ui/inline-link";
import type { Register } from "@/domain/integrations/contract/define-integration";
import {
	GitHubAvatar,
	GitHubIdentity,
	type GitHubActor,
} from "@/integrations/github/components/Identity";
import { Label as Badge } from "@/integrations/github/components/Label";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { State } from "@/integrations/github/components/State";
import {
	checks,
	suiteChecks,
	decisions,
	deployments,
	merge,
	queue,
	reviewers,
	rollup,
	unseen,
} from "@/integrations/github/components/states";
import { metrics } from "@/integrations/github/foundations/metrics";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { address } from "@/lib/external-address";
import { formatNumber } from "@/lib/numbers";
import r from "./Checks.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubReviewer {
	actor: GitHubActor;
	href?: string;
	state: ReviewerState;
	/** Authorized destination where a writer can ask for another review. */
	requestReviewUrl?: string;
}

export function GitHubReviewers({
	people,
	register = "native",
	level,
}: {
	people: readonly GitHubReviewer[];
	register?: Register;
	/** Set it where the list is a section of a page. */
	level?: 2 | 3;
}) {
	const compact = register === "compact";
	const Title = level === undefined ? "b" : (`h${level}` as const);
	return (
		<div className={cn(s.base, s.stack, r.reviewers, compact && s.compact)}>
			<Title className={cn(s.muted, r.title)}>Reviewers</Title>
			{people.length === 0 && <span className={s.muted}>No reviews</span>}
			{people.map(({ actor, state, requestReviewUrl, href }) => {
				const status = definitionFor(reviewers, state, unseen);
				const url = state === "REQUESTED" ? undefined : address(requestReviewUrl);
				return (
					<div className={s.group} key={actor.kind + actor.login}>
						<ProviderLink href={href}>
							<GitHubIdentity actor={actor} register={register} />
						</ProviderLink>
						<span className={cn(s.end, s.line)}>
							{url && (
								<a
									href={url.href}
									className={cn(s.line, r.request)}
									target="_blank"
									rel="noopener noreferrer"
								>
									<SyncIcon />
									<span className="sr-only">
										Open the pull request to request another review from {actor.login}
									</span>
									<OutboundMark />
								</a>
							)}
							<span title={status.label}>
								<status.icon size={metrics.icon} className={status.ink} aria-label={status.label} />
							</span>
						</span>
					</div>
				);
			})}
		</div>
	);
}

export interface GitHubRun {
	name: string;
	state: keyof typeof checks;
	duration?: string;
	required?: boolean;
}

type CheckRun = Omit<GitHubRun, "state"> & { state: string; group?: string; href?: string };
const runStates = { ...suiteChecks, ERROR: deployments.ERROR };

export function GitHubCheckRun({
	run,
	register = "native",
}: {
	run: CheckRun;
	register?: Register;
}) {
	const compact = register === "compact";
	const value = definitionFor(runStates, run.state, unseen);
	const Icon = value.icon;
	const outcome = run.state === "FAILURE" ? "Failing" : value.label;
	const result = run.state === "SUCCESS" ? "Successful in" : `${outcome} after`;
	return (
		<div className={cn(s.base, s.group, r.run, compact && s.compact)}>
			<Icon aria-hidden className={value.ink} size={compact ? metrics.compact : metrics.icon} />
			<div className={s.grow}>
				{run.group !== undefined && (
					<span className={s.muted}>
						<bdi>{run.group}</bdi> /{" "}
					</span>
				)}
				<ProviderLink href={run.href}>
					<bdi>{run.name}</bdi>
				</ProviderLink>{" "}
				<small className={s.muted}>
					{run.duration === undefined ? value.label : `${result} ${run.duration}`}
				</small>
			</div>
			{run.required === true && <Badge text="Required" tone="secondary" />}
		</div>
	);
}

export interface GitHubMergeData {
	decision?: ReviewDecision;
	reviewSummary?: string;
	checks?: { state: keyof typeof rollup; runs?: readonly GitHubRun[] };
	mergeState?: keyof typeof merge;
	details?: string;
	autoMerge?: { method: "squash" | "rebase" | "merge"; actor: string };
}

const outcomes: readonly { label: string; states: readonly string[] }[] = [
	{ label: "failing", states: ["FAILURE", "TIMED_OUT", "ERROR", "STARTUP_FAILURE"] },
	{ label: "action required", states: ["ACTION_REQUIRED"] },
	{
		label: "pending",
		states: ["EXPECTED", "REQUESTED", "QUEUED", "PENDING", "WAITING", "IN_PROGRESS"],
	},
	{ label: "cancelled", states: ["CANCELLED"] },
	{ label: "skipped", states: ["SKIPPED"] },
	{ label: "stale", states: ["STALE"] },
	{ label: "neutral", states: ["NEUTRAL"] },
	{ label: "completed", states: ["COMPLETED"] },
	{ label: "successful", states: ["SUCCESS"] },
];
function groupChecks(runs: readonly CheckRun[]) {
	const groups = outcomes.flatMap(({ label, states }) => {
		const jobs = runs.filter((run) => states.includes(run.state));
		const first = jobs[0];
		return first ? [{ label, jobs, ink: definitionFor(runStates, first.state, unseen).ink }] : [];
	});
	const unknown = runs.filter((run) => !outcomes.some(({ states }) => states.includes(run.state)));
	if (unknown.length > 0) {
		groups.push({ label: "unknown", jobs: unknown, ink: unseen.ink });
	}
	return groups;
}
export function GitHubCheckGroups({ runs }: { runs: readonly CheckRun[] }) {
	return <CheckGroups groups={groupChecks(runs)} register="native" />;
}
function CheckGroups({
	groups,
	register,
}: {
	groups: ReturnType<typeof groupChecks>;
	register: Register;
}) {
	return (
		<div className={cn(s.box, r.outcomes)}>
			{groups.map(({ label, jobs }) => (
				<details open={jobs.length <= 5 || label !== "successful"} key={label}>
					<summary>
						{label === "action required"
							? "Action required"
							: `${formatNumber(jobs.length)} ${label} ${jobs.length === 1 ? "check" : "checks"}`}
					</summary>
					{jobs.map((run, index) => (
						<GitHubCheckRun register={register} key={index} run={run} />
					))}
				</details>
			))}
		</div>
	);
}
function CheckSummary({
	data,
	register,
}: {
	data: NonNullable<GitHubMergeData["checks"]>;
	register: Register;
}) {
	const { runs, state } = data;
	if (!runs || runs.length === 0) {
		return <State state={rollup[state]} register={register} />;
	}
	const groups = groupChecks(runs);
	const summary = groups
		.map(({ label, jobs }, index) => {
			const count = formatNumber(jobs.length);
			if (label === "action required") {
				return jobs.length === 1 ? "1 check requires action" : `${count} checks require action`;
			}
			const suffix = jobs.length === 1 ? " check" : " checks";
			return `${count} ${label}${index === groups.length - 1 ? suffix : ""}`;
		})
		.join(", ");
	const compact = register === "compact";
	let offset = 0;
	return (
		<>
			<div className={r.summary}>
				<svg
					width={compact ? metrics.inline : metrics.large}
					height={compact ? metrics.inline : metrics.large}
					viewBox="0 0 32 32"
					aria-hidden
				>
					{groups.map(({ label, jobs, ink }) => {
						const start = offset;
						offset += (100 * jobs.length) / runs.length;
						const length = offset - start;
						const gap = groups.length > 1 ? Math.min(1, length / 4) : 0;
						return (
							<circle
								key={label}
								cx="16"
								cy="16"
								r="13"
								stroke="currentColor"
								strokeWidth="5"
								fill="none"
								pathLength={100}
								transform="rotate(-90 16 16)"
								strokeDasharray={`${length - gap} 100`}
								strokeDashoffset={-start}
								className={ink}
							/>
						);
					})}
				</svg>
				<div>
					<b>{rollup[state].label}</b>
					<div className={s.muted}>{summary}</div>
				</div>
			</div>
			<CheckGroups groups={groups} register={register} />
		</>
	);
}
export function GitHubMergeBox({
	data,
	register = "native",
}: {
	data: GitHubMergeData;
	register?: Register;
}) {
	const compact = register === "compact";
	return (
		<div
			className={cn(s.base, s.box, r.panel, compact && s.compact)}
			data-compact={compact || undefined}
		>
			{data.decision && (
				<div className={s.stack}>
					<State state={decisions[data.decision]} register={register} />
					{data.reviewSummary !== undefined && (
						<span className={s.muted}>{data.reviewSummary}</span>
					)}
				</div>
			)}
			{data.checks && (
				<div className={s.stack}>
					<CheckSummary data={data.checks} register={register} />
				</div>
			)}
			{data.mergeState && (
				<div className={s.stack}>
					<State state={merge[data.mergeState]} register={register} />
					{data.details !== undefined && <span className={s.muted}>{data.details}</span>}
				</div>
			)}
			{data.autoMerge && (
				<div className={cn(s.group, s.foot)}>
					<State state={merge.AUTO} register={register} />{" "}
					<span>
						by <bdi className={s.at}>{data.autoMerge.actor}</bdi> · {data.autoMerge.method}
					</span>
				</div>
			)}
		</div>
	);
}

export interface GitHubQueueEntry {
	number: number;
	title: string;
	position: number;
	state: keyof typeof queue;
	actor?: GitHubActor;
	when?: string;
	head?: string;
	groupSha?: string;
	runs?: readonly GitHubRun[];
}
export function GitHubQueue({
	skipped,
	base,
	entries,
	register = "native",
}: {
	base: string;
	entries: readonly GitHubQueueEntry[];
	skipped?: number;
	register?: Register;
}) {
	const compact = register === "compact";
	return (
		<div className={cn(s.base, s.box, compact && s.compact)}>
			<div className={cn(s.head, s.group)}>
				<GitMergeQueueIcon />
				<b>Merge queue</b>
				<GitHubBranch name={base} />
			</div>
			<div className={cn(s.group, s.pad)}>
				<b>Queued to merge</b>
				<span className={cn(s.end, s.line, s.muted)}>
					{formatNumber(entries.length)} queued{" "}
					{skipped !== undefined && <> · {formatNumber(skipped)} skipped</>}
				</span>
			</div>
			{entries.map((item) => (
				<div key={item.number} className={s.row}>
					{item.actor && (
						<GitHubAvatar actor={item.actor} size={compact ? metrics.avatar : metrics.stack} />
					)}
					<div className={cn(s.stack, s.grow)}>
						<div className={s.group}>
							<bdi className={s.at}>{item.title}</bdi>
							{item.head !== undefined && <GitHubBranch name={item.head} />}
						</div>
						<small className={s.muted}>
							#{item.number}
							{(item.actor !== undefined || item.when !== undefined) && " enqueued"}
							{item.when !== undefined && ` ${item.when}`}
							{item.actor && (
								<>
									{" "}
									by <bdi>{item.actor.login}</bdi>
								</>
							)}
						</small>
						<div className={s.group}>
							<small className={s.muted}>Position {formatNumber(item.position)}</small>
							<State state={queue[item.state]} register="compact" />
						</div>
						{(item.groupSha !== undefined || (item.runs?.length ?? 0) > 0) && (
							<details className={r.mergeGroup}>
								<summary>Merge group details</summary>
								{item.groupSha !== undefined && (
									<small className={s.muted}>
										Merge group <code>{item.groupSha}</code>
									</small>
								)}
								{item.runs?.map((run) => (
									<GitHubCheckRun run={run} key={run.name} register={register} />
								))}
							</details>
						)}
					</div>
				</div>
			))}
		</div>
	);
}

export interface GitHubWorkflowData {
	name: string;
	number: number;
	trigger: string;
	actor: GitHubActor;
	sha: string;
	branch: string;
	state: keyof typeof checks;
	stages: readonly { name: string; jobs: readonly GitHubRun[] }[];
}
export function GitHubWorkflow({
	run,
	register = "native",
}: {
	run: GitHubWorkflowData;
	register?: Register;
}) {
	const compact = register === "compact";
	return (
		<div className={cn(s.base, s.frame)}>
			<div className={cn(s.box, compact && s.compact)}>
				<div className={cn(s.stack, s.pad)}>
					<div className={s.group}>
						<WorkflowIcon />
						<bdi className={s.at}>{run.name}</bdi>
						<span className={s.muted}>#{run.number}</span>
						<State state={checks[run.state]} register={register} />
					</div>
					<div className={cn(s.group, s.muted)}>
						<GitHubIdentity actor={run.actor} register="compact" />
						<span>{run.trigger}</span>
						<code>{run.sha}</code>
						<GitBranchIcon />
						<GitHubBranch name={run.branch} />
					</div>
				</div>
				<div className={cn(s.foot, r.graph, compact && r.stacked)}>
					{run.stages.map((stage) => (
						<div className={cn(s.stack, r.stage)} key={stage.name}>
							<span className="sr-only">{stage.name}</span>
							{stage.jobs.map((job) => {
								const state = checks[job.state];
								const prefix = `${run.name} / `;
								return (
									<div key={job.name} className={cn(s.box, s.group, r.node)}>
										<state.icon className={state.ink} aria-label={state.label} />
										<bdi className={cn(s.grow, s.at)}>
											{job.name.startsWith(prefix) ? job.name.slice(prefix.length) : job.name}
										</bdi>
										{job.duration !== undefined && (
											<small className={s.muted}>{job.duration}</small>
										)}
									</div>
								);
							})}
						</div>
					))}
				</div>
			</div>
		</div>
	);
}

export interface GitHubDeploymentData {
	environment: string;
	actor: GitHubActor;
	when: string;
	state: keyof typeof deployments;
	sha: string;
	branch: string;
}
export function GitHubDeployment({
	deployment,
	register = "native",
}: {
	deployment: GitHubDeploymentData;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, register === "compact" && s.compact)}>
			<div className={s.group}>
				<RocketIcon />
				<bdi className={s.at}>{deployment.environment}</bdi>
				<State state={deployments[deployment.state]} register={register} />
			</div>
			<div className={cn(s.group, s.muted)}>
				<GitHubIdentity actor={deployment.actor} register="compact" />
				<GitHubBranch name={deployment.branch} />
				<code>{deployment.sha}</code>
				<ClockIcon size={metrics.small} />
				{deployment.when}
			</div>
		</div>
	);
}
