import { SyncIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ReviewerState } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OutboundMark } from "@/components/ui/inline-link";
import type { Register } from "@/integrations/define-integration";
import { GitHubIdentity, type GitHubActor } from "@/integrations/github/components/Identity";
import { Label as Badge } from "@/integrations/github/components/Label";
import {
	type checks,
	suiteChecks,
	deployments,
	reviewers,
	unseen,
} from "@/integrations/github/components/states";
import { metrics } from "@/integrations/github/foundations/metrics";
import { ProviderLink } from "@/integrations/items/ProviderLink";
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
