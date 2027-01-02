import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitLabClockIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import { glSize } from "@/integrations/gitlab/foundations/scale";

import { Badge } from "@/integrations/gitlab/components/Badge";
import { GitLabLog, type Diff } from "@/integrations/gitlab/components/Diff";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { StatusHint, State } from "@/integrations/gitlab/components/State";
import { GitLabTabs } from "@/integrations/gitlab/components/Tabs";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { ci, type Job, type Pipeline, type Stage } from "./pipeline-state";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabStages({
	stages,
	register,
}: {
	stages: readonly Stage[];
	register: Register;
}) {
	return (
		<ol className={cn(css.base, css.mini)} aria-label="Pipeline stages">
			{stages.map((stage) => {
				const value = ci[stage.result];
				const label = stage.result === "blocked" ? "Waiting for manual action" : value.label;
				return (
					<li key={stage.name}>
						<StatusHint label={`${stage.name} · ${label}`}>
							<State
								value={value}
								decorative
								size={register === "compact" ? glSize.icon : glSize.large}
							/>
						</StatusHint>
					</li>
				);
			})}
		</ol>
	);
}

export function GitLabJob({ job, register }: { job: Job; register: Register }) {
	return (
		<div className={cn(css.base, css.job)}>
			<State value={ci[job.result]} size={register === "compact" ? glSize.icon : glSize.large} />
			<span className={cn(css.grow, css.stack)}>
				<bdi>{job.name}</bdi>
				{job.result === "warning" && <span className={css.subtle}>{ci.warning.label}</span>}
			</span>
			{job.duration !== undefined && <span className={css.subtle}>{job.duration}</span>}
		</div>
	);
}

export function GitLabCoverage({
	coverage,
	register,
}: {
	coverage: NonNullable<Pipeline["coverage"]>;
	register: Register;
}) {
	const delta = coverage.change;
	return (
		<div className={cn(css.base, css.row)}>
			<icon.StatusHealth />
			<span>Test coverage</span>
			<b className={register === "native" ? css.coverage : undefined}>
				{coverage.percent.toFixed(2)}%
			</b>
			<span
				className={cn(
					delta < 0 && tone.danger,
					delta > 0 && tone.success,
					delta === 0 && tone.neutral,
				)}
			>
				({delta > 0 ? "+" : ""}
				{delta.toFixed(2)}%)
			</span>
		</div>
	);
}

export function GitLabPipeline({ pipeline, register }: { pipeline: Pipeline; register: Register }) {
	const { stages, ref, sha, source, id, result, duration, coverage } = pipeline;
	const compact = register === "compact";
	const count = stages.reduce((n, stage) => n + stage.jobs.length, 0);
	return (
		<div className={cn(css.base, css.panel, css.frame, compact && css.dense)}>
			<div className={css.inset}>
				<Badge value={ci[result]} register={register} />
				<span className={css.strong}>
					Pipeline <bdi className={css.code}>#{id}</bdi>
				</span>
				<span className={css.tag}>{source}</span>
				{result === "blocked" && <span className={css.subtle}>Waiting for manual action</span>}
				{duration !== undefined && (
					<span className={cn(css.row, css.subtle)}>
						<GitLabClockIcon size={glSize.inline} />
						{duration}
					</span>
				)}
			</div>
			<div className={css.refLine}>
				<GitLabReference register={register} value={{ kind: "branch", name: ref }} />
				<icon.Commit />
				<GitLabReference register={register} value={{ kind: "commit", sha }} />
				{stages.length > 0 && <GitLabStages stages={stages} register={register} />}
			</div>
			{stages.length > 0 && (
				<>
					<div className={css.tabs}>
						<GitLabTabs active="Pipeline" tabs={[{ name: "Pipeline" }, { name: "Jobs", count }]} />
					</div>
					<ol className={css.graph} aria-label="Jobs by stage">
						{stages.map((stage) => (
							<li key={stage.name} className={css.stage}>
								<b>{stage.name}</b>
								{stage.jobs.map((job) => (
									<GitLabJob key={job.name} job={job} register={register} />
								))}
							</li>
						))}
					</ol>
				</>
			)}
			{coverage && (
				<div className={css.inset}>
					<GitLabCoverage register={register} coverage={coverage} />
				</div>
			)}
		</div>
	);
}

export function GitLabJobTrace({
	job,
	stage,
	id,
	log,
	start,
	register,
}: {
	job: Job;
	stage: string;
	id: number;
	log: Diff;
	start: number;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.stack)}>
			<div className={css.row}>
				<Badge value={ci[job.result]} register={register} />
				<b>{job.name}</b>
				<span className={css.subtle}>#{id}</span>
				<span className={css.tag}>{stage}</span>
				{job.duration !== undefined && <span className={css.subtle}>{job.duration}</span>}
			</div>
			<GitLabLog log={log} register={register} start={start} />
		</div>
	);
}
