import { GitCommitIcon, WorkflowIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { WorkCheckRuns } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { useNow } from "@/lib/hooks/use-now";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubAnnotation, type GitHubAnnotationData } from "@/integrations/github/components/Diff";
import { GitHubReference } from "@/integrations/github/components/Reference";
import { checks } from "@/integrations/github/components/states";
import { Timestamp } from "@/integrations/github/components/Timestamp";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { asDate, durationBetween } from "@/lib/dates";
import { GitHubJob, type GitHubJobData } from "./Job";
import { GitHubCheckGroups, type GitHubWorkflowData } from "./MergeBox";
import { GitHubPullHeader, type GitHubPull } from "./Work";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

interface SnapshotProps {
	snapshot: WorkCheckRuns;
	headSha?: string;
	commitUrl?: string;
}
function SnapshotChecks({ snapshot, headSha, commitUrl }: SnapshotProps) {
	const { runs, sha, observedAt, complete } = snapshot;
	const observed = asDate(observedAt);
	const now = new Date(useNow());
	return (
		<div className={cn(s.base, s.stack)}>
			<div className={cn(s.group, s.muted)}>
				Checks for{" "}
				<ProviderLink href={commitUrl}>
					<GitHubReference
						place={{
							kind: "commit",
							sha:
								headSha !== sha && headSha?.slice(0, 7) === sha.slice(0, 7) ? sha : sha.slice(0, 7),
						}}
					/>
				</ProviderLink>
				<CopyButton value={sha} aria-label="Copy checked commit hash" />
				{observed && <Timestamp at={observed} asOf={now} />}
				{!complete && <span>Some checks may be missing.</span>}
			</div>
			{runs.length > 0 && (
				<GitHubCheckGroups
					runs={runs.map(({ name, state, group, url, startedAt, finishedAt, finished }) => {
						const start = asDate(startedAt);
						const end = asDate(finishedAt);
						const duration =
							finished && start && end && end >= start ? durationBetween(start, end) : undefined;
						return { name, state: state.toUpperCase(), group, href: url, duration };
					})}
				/>
			)}
		</div>
	);
}
interface WorkflowProps {
	work: GitHubPull;
	run: GitHubWorkflowData;
	earlierRevision?: boolean;
	job: GitHubJobData;
	annotations?: readonly GitHubAnnotationData[];
	register?: Register;
}
export function GitHubChecks(props: SnapshotProps | WorkflowProps) {
	if ("snapshot" in props) {
		return <SnapshotChecks {...props} />;
	}
	const { work, run, earlierRevision = false, job, annotations, register = "native" } = props;
	const jobs = run.stages.flatMap((stage) => stage.jobs);
	return (
		<div className={cn(s.base, s.stack, s.frame, c.checks)}>
			<GitHubPullHeader work={work} tab="Checks" register={register} />
			<div className={cn(s.group, s.muted)}>
				<GitCommitIcon /> {earlierRevision ? "Earlier revision" : "Commit"} <code>{run.sha}</code>
			</div>
			<div className={c.files} data-compact={register === "compact" || undefined}>
				<details open className={c.jobs}>
					<summary>
						<span className={s.line}>
							<WorkflowIcon />
							<b>{run.name}</b> <span className={s.muted}>#{run.number}</span>
						</span>
					</summary>
					{jobs.map((item) => {
						const value = checks[item.state];
						const prefix = `${run.name} / `;
						const name = item.name.startsWith(prefix) ? item.name.slice(prefix.length) : item.name;
						const current = job.workflow === run.name && name === job.name;
						return (
							<div className={s.group} key={item.name} data-current={current || undefined}>
								{current && <span className="sr-only">Selected job</span>}
								<value.icon className={value.ink} aria-label={value.label} />
								<bdi className={s.grow}>{name}</bdi>
								{item.duration !== undefined && <small className={s.muted}>{item.duration}</small>}
							</div>
						);
					})}
				</details>
				<div className={s.stack}>
					<GitHubJob job={job} register={register} />
					{annotations && annotations.length > 0 && (
						<div className={s.box}>
							<div className={cn(s.head, s.group)}>
								<b>Annotations</b>
							</div>
							{annotations.map((item, i) => (
								<GitHubAnnotation key={i} annotation={item} />
							))}
						</div>
					)}
				</div>
			</div>
		</div>
	);
}
