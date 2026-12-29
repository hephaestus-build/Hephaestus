import { GitCommitIcon, WorkflowIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/integrations/define-integration";
import { GitHubAnnotation, type GitHubAnnotationData } from "@/integrations/github/components/Diff";
import { checks } from "@/integrations/github/components/states";
import { GitHubJob, type GitHubJobData } from "./Job";
import type { GitHubWorkflowData } from "./MergeBox";
import { GitHubPullHeader, type GitHubPull } from "./Work";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function GitHubChecks({
	work,
	run,
	earlierRevision = false,
	job,
	annotations,
	register = "native",
}: {
	work: GitHubPull;
	run: GitHubWorkflowData;
	earlierRevision?: boolean;
	job: GitHubJobData;
	annotations?: readonly GitHubAnnotationData[];
	register?: Register;
}) {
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
