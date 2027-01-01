import { WorkflowIcon, ChevronRightIcon, ClockIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubLog, type GitHubLogData } from "@/integrations/github/components/Diff";
import { State } from "@/integrations/github/components/State";
import { checks } from "@/integrations/github/components/states";
import { GitHubCheckRun, type GitHubRun } from "./MergeBox";
import c from "@/integrations/github/foundations/Pieces.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubJobData {
	workflow: string;
	name: string;
	state: GitHubRun["state"];
	duration?: string;
	steps: readonly (GitHubRun & { log?: GitHubLogData })[];
}
export function GitHubJob({
	job,
	register = "native",
}: {
	job: GitHubJobData;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.box, register === "compact" && s.compact)}>
			<div className={cn(s.group, s.head)}>
				<WorkflowIcon />
				<bdi>{job.workflow}</bdi>
				<ChevronRightIcon className={s.muted} />
				<bdi className={s.at}>{job.name}</bdi>
				<State state={checks[job.state]} register={register} />
				{job.duration !== undefined && (
					<small className={cn(s.end, s.line, s.muted)}>
						<ClockIcon />
						{job.duration}
					</small>
				)}
			</div>
			{job.steps.map((step, i) => (
				<div key={i} className={c.step}>
					<GitHubCheckRun run={step} register={register} />
					{step.log && <GitHubLog log={step.log} register={register} />}
				</div>
			))}
		</div>
	);
}
