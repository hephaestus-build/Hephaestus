import { cn } from "cn";
import type { GitLabDetail, WorkTestReport } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import type { NativeState } from "@/integrations/define-integration";
import { adapter } from "@/integrations/gitlab/artwork";
import { QuestionO, Tests } from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { indicator, successRate } from "@/integrations/gitlab/items/pull-request/Tests";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { asDate, durationBetween } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { GitLabAlert } from "./Alert";
import { Badge } from "./Badge";
import { Button } from "./Button";
import { Progress } from "./Progress";
import { GitLabReference } from "./Reference";
import { State } from "./State";
import { state } from "./states";
import { Age } from "./Timestamp";
import { sidebarParts } from "./work-sidebar";
import page from "./WorkPage.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

type CheckRuns = NonNullable<GitLabDetail["checkRuns"]>;

/** The status that the tool reported for the pipeline, or the summary of the head checks. */
export function pipelineStatus({ pipelineStatus: reported, work }: GitLabDetail) {
	if (hasText(reported)) {
		const status = adapter.state("scm.pipeline", reported);
		return status
			? { ...status, label: `Pipeline ${status.label.toLowerCase()}` }
			: state("Pipeline status unknown", QuestionO);
	}
	return work.checks && adapter.state("scm.check_rollup", work.checks);
}

function jobStatus(code: string): NativeState {
	return adapter.state("scm.job", code) ?? state("Job status unknown", QuestionO);
}

function plural(count: number, one: string, many: string) {
	return `${formatNumber(count)} ${count === 1 ? one : many}`;
}

function CommitRef({ sha, url, label }: { sha: string; url?: string; label: string }) {
	return (
		<span className={css.pair}>
			<ProviderLink href={url}>
				<GitLabReference value={{ kind: "commit", sha: sha.slice(0, 8) }} register="compact" />
			</ProviderLink>
			<CopyButton value={sha} aria-label={label} />
		</span>
	);
}

export function PipelineJobs({
	checkRuns,
	commitUrl,
	register = "compact",
}: {
	checkRuns: CheckRuns;
	commitUrl?: string;
	register?: "native" | "compact";
}) {
	const stages = new Map<string, typeof checkRuns.runs>();
	for (const job of checkRuns.runs) {
		const stage = job.group ?? "";
		const jobs = stages.get(stage) ?? [];
		jobs.push(job);
		stages.set(stage, jobs);
	}
	return (
		<div className={cn(css.panel, register === "compact" && css.dense)}>
			<div className={css.bar}>
				<b>Jobs</b>
				<CommitRef sha={checkRuns.sha} url={commitUrl} label="Copy checked commit hash" />
				<span className={css.subtle}>
					Checked <Age at={checkRuns.observedAt} />
				</span>
			</div>
			{!checkRuns.complete && <p className={css.inset}>The job list is incomplete.</p>}
			{checkRuns.complete && checkRuns.runs.length === 0 && (
				<p className={css.inset}>No jobs for this commit.</p>
			)}
			{checkRuns.runs.length > 0 && (
				<div className={cn(css.graph, register === "native" && page.graph)}>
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
									const start = asDate(job.startedAt);
									const end = asDate(job.finishedAt);
									return (
										<li
											key={JSON.stringify([job.group, job.name, index])}
											className={cn(css.job, "w-full")}
										>
											<Badge value={jobStatus(job.state)} register="compact" />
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

function testWords({ total, passed }: Pick<WorkTestReport, "total" | "passed">) {
	return `${formatNumber(passed)} of ${formatNumber(total)} passed`;
}

/** One row for each fact about the latest pipeline. The jobs and the suites are on their own tab. */
export function PipelineWidget({
	detail,
	onOpen,
}: {
	detail: GitLabDetail;
	/** Opens the tab with the jobs and the tests. Leave it out where the page has no such tab. */
	onOpen?: () => void;
}) {
	const { jobs, report } = sidebarParts(detail);
	const status = pipelineStatus(detail);
	if (!status && !jobs && !report) {
		return null;
	}
	const tally = new Map<string, { value: NativeState; count: number }>();
	for (const job of jobs?.complete === true ? jobs.runs : []) {
		const value = jobStatus(job.state);
		const entry = tally.get(value.label) ?? { value, count: 0 };
		entry.count += 1;
		tally.set(value.label, entry);
	}
	return (
		<div className={cn(css.panel, page.widget)}>
			{(status ?? jobs) && (
				<div className={cn(css.inset, page.widgetRow)}>
					{status && <State value={status} decorative size={glSize.large} />}
					<div className={cn(css.grow, css.stack)}>
						<div className={css.row}>
							<b>
								{status ? (
									<ProviderLink href={detail.pipelineUrl}>{status.label}</ProviderLink>
								) : (
									"Pipeline"
								)}
							</b>
							{jobs && (
								<span className={css.pair}>
									for
									<CommitRef
										sha={jobs.sha}
										url={jobs.sha === detail.headSha ? detail.commitUrl : undefined}
										label="Copy checked commit hash"
									/>
								</span>
							)}
						</div>
						{tally.size > 0 && (
							<ul className={cn(css.row, css.subtle)} aria-label="Jobs by status">
								{Array.from(tally.values(), ({ value, count }) => (
									<li key={value.label} className={css.pair}>
										<State value={value} decorative size={glSize.icon} />
										{formatNumber(count)} {value.label.toLowerCase()}
									</li>
								))}
							</ul>
						)}
					</div>
					{onOpen && jobs && (
						<Button small onClick={onOpen}>
							View jobs
						</Button>
					)}
				</div>
			)}
			{report && (
				<div className={cn(css.inset, page.widgetRow)}>
					<span className={page.widgetIcon}>
						<Tests />
					</span>
					<div className={cn(css.grow, css.row)}>
						<b>Test summary</b>
						<span>{testWords(report)}</span>
						{report.failed > 0 && <span>{formatNumber(report.failed)} failed</span>}
						{report.errors > 0 && <span>{plural(report.errors, "error", "errors")}</span>}
					</div>
					{onOpen && (
						<Button small onClick={onOpen}>
							View tests
						</Button>
					)}
				</div>
			)}
		</div>
	);
}

const columns = [
	["failed", "Failed"],
	["errors", "Errors"],
	["skipped", "Skipped"],
	["passed", "Passed"],
	["total", "Total"],
] as const;

function TestResults({ report, level }: { report: WorkTestReport; level: 2 | 3 }) {
	const Title = `h${level}` as const;
	const rate = successRate(report);
	return (
		<section className={cn(css.frame, css.stack, page.block)} aria-label="Tests">
			<Title className={page.sectionTitle}>Tests</Title>
			<div className={css.results}>
				<div className={css.row}>
					<span>{plural(report.total, "test", "tests")}</span>
					<span>{plural(report.failed, "failure", "failures")}</span>
					<span>{plural(report.errors, "error", "errors")}</span>
					<span>{plural(report.skipped, "skipped test", "skipped tests")}</span>
					<span>{rate}% success rate</span>
				</div>
				<Progress count={rate} total={100} label="Success rate" tone={indicator(rate)} />
			</div>
			{report.partial && <GitLabAlert variant="info" text="Only some test suites are available." />}
			{report.suites.length > 0 && (
				<table className={css.testTable}>
					<thead>
						<tr>
							<th scope="col">Suite</th>
							{columns.map(([key, name]) => (
								<th key={key} scope="col">
									{name}
								</th>
							))}
						</tr>
					</thead>
					<tbody>
						{report.suites.map((suite, index) => (
							<tr key={index}>
								<th scope="row">
									<bdi>{suite.name}</bdi>
								</th>
								{columns.map(([key, name]) => (
									<td key={key}>
										<span aria-hidden="true">{name}</span>
										{formatNumber(suite[key])}
									</td>
								))}
							</tr>
						))}
					</tbody>
				</table>
			)}
		</section>
	);
}

/** The latest pipeline: its status, the jobs of each stage, and the test suites of that commit. */
export function PipelinePanel({ detail, level }: { detail: GitLabDetail; level: 2 | 3 }) {
	const { jobs, latestCommit, report } = sidebarParts(detail);
	const status = pipelineStatus(detail);
	const Title = `h${level}` as const;
	return (
		<div className={page.blocks}>
			<section className={cn(css.stack, page.block)} aria-label="Pipeline">
				<Title className={page.sectionTitle}>Pipeline</Title>
				<div className={css.row}>
					{status && (
						<ProviderLink href={detail.pipelineUrl}>
							<Badge value={status} register="native" />
						</ProviderLink>
					)}
					{latestCommit !== undefined && (
						<span className={css.pair}>
							Latest commit
							<CommitRef sha={latestCommit} url={detail.commitUrl} label="Copy commit hash" />
						</span>
					)}
				</div>
				{jobs && (
					<PipelineJobs
						register="native"
						checkRuns={jobs}
						commitUrl={detail.headSha === jobs.sha ? detail.commitUrl : undefined}
					/>
				)}
			</section>
			{report && <TestResults report={report} level={level} />}
		</div>
	);
}

export function hasPipeline(detail: GitLabDetail) {
	const { jobs, latestCommit, report } = sidebarParts(detail);
	return (
		pipelineStatus(detail) !== undefined ||
		jobs !== undefined ||
		latestCommit !== undefined ||
		report !== undefined
	);
}
