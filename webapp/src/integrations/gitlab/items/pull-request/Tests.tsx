import { cn } from "cn";
import type { Register } from "@/integrations/define-integration";
import { Progress } from "@/integrations/gitlab/components/Progress";
import { GitLabTabs } from "@/integrations/gitlab/components/Tabs";
import { formatNumber } from "@/lib/numbers";
import type { Pipeline } from "./pipeline-state";
import { GitLabPipelineSummary } from "./PipelineSummary";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

interface Results {
	failed: number;
	errors: number;
	passed: number;
	skipped: number;
	duration: string;
}

export interface PipelineTests extends Results {
	jobs?: readonly (Results & { name: string })[];
}

const columns = [
	["duration", "Execution time"],
	["failed", "Failed"],
	["errors", "Errors"],
	["skipped", "Skipped"],
	["passed", "Passed"],
	["total", "Total"],
] as const;

function countTests({ failed, errors, passed, skipped }: Results) {
	return failed + errors + passed + skipped;
}

/** The share of the tests that ran and passed. A skipped test did not run. */
export function successRate({
	passed,
	total,
	skipped,
}: {
	passed: number;
	total: number;
	skipped: number;
}) {
	const completed = total - skipped;
	return completed > 0 ? Number(((100 * passed) / completed).toFixed(2)) : 0;
}

export function indicator(rate: number) {
	if (rate < 33) {
		return "danger";
	}
	if (rate < 66) {
		return "warning";
	}
	return rate < 90 ? "info" : "success";
}

export function GitLabTests({
	pipeline,
	report,
	register,
}: {
	pipeline: Pipeline;
	report: PipelineTests;
	register: Register;
}) {
	const total = countTests(report);
	const rate = successRate({ ...report, total });
	return (
		<div className={cn(css.base, css.frame, css.sections, register === "compact" && css.dense)}>
			<GitLabPipelineSummary pipeline={pipeline} register={register} />
			<GitLabTabs
				active="Tests"
				tabs={[
					{ name: "Pipeline" },
					{ name: "Jobs", count: pipeline.stages.reduce((n, stage) => n + stage.jobs.length, 0) },
					{ name: "Tests", count: total },
				]}
			/>
			<div className={css.results}>
				<b className={css.title}>Summary</b>
				<div className={css.row}>
					<span>
						{formatNumber(total)} {total === 1 ? "test" : "tests"}
					</span>
					<span>
						{formatNumber(report.failed)} {report.failed === 1 ? "failure" : "failures"}
					</span>
					<span>
						{formatNumber(report.errors)} {report.errors === 1 ? "error" : "errors"}
					</span>
					<span>{rate}% success rate</span>
					<span>{report.duration}</span>
				</div>
				<Progress count={rate} total={100} label="Success rate" tone={indicator(rate)} />
			</div>
			{report.jobs && report.jobs.length > 0 && (
				<table className={css.testTable}>
					<caption className={css.title}>Jobs</caption>
					<thead>
						<tr>
							<th scope="col">Job</th>
							{columns.map(([key, name]) => (
								<th key={key} scope="col">
									{name}
								</th>
							))}
						</tr>
					</thead>
					<tbody>
						{report.jobs.map((job) => (
							<tr key={job.name}>
								<th scope="row">
									<bdi>{job.name}</bdi>
								</th>
								{columns.map(([key, name]) => (
									<td key={key}>
										<span aria-hidden="true">{name}</span>
										{key === "duration"
											? job.duration
											: formatNumber(key === "total" ? countTests(job) : job[key])}
									</td>
								))}
							</tr>
						))}
					</tbody>
				</table>
			)}
		</div>
	);
}
