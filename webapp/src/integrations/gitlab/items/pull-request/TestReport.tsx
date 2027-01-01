import { cn } from "cn";
import type { WorkTestReport } from "@/api/types.gen";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitLabAlert } from "@/integrations/gitlab/components/Alert";
import { Code } from "@/integrations/gitlab/components/Code";
import { Progress } from "@/integrations/gitlab/components/Progress";
import { State } from "@/integrations/gitlab/components/State";
import { Tests } from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { formatNumber } from "@/lib/numbers";
import { ci } from "./pipeline-state";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const outcomes = {
	failed: "Newly failed tests",
	error: "Newly encountered errors",
	existing: "Existing failures",
	resolved: "Resolved failures",
	unknown: "Failed tests",
};
interface TestCase {
	name: string;
	file: string;
	job: string;
	duration?: string;
	message?: string;
}
export type TestReport = { total: number; passed: number } & (
	| {
			baseline: string;
			changes: readonly (TestCase & { result: Exclude<keyof typeof outcomes, "unknown"> })[];
	  }
	| { baseline?: never; changes: readonly (TestCase & { result: "unknown" })[] }
);

function Counts({ counts }: { counts: Pick<WorkTestReport, "failed" | "skipped" | "errors"> }) {
	return (
		<span className={css.row}>
			<span>{formatNumber(counts.failed)} failed</span>
			<span>{formatNumber(counts.skipped)} skipped</span>
			<span>
				{formatNumber(counts.errors)} {counts.errors === 1 ? "error" : "errors"}
			</span>
		</span>
	);
}

export function GitLabTestReport({
	report,
	register,
}: {
	report: TestReport | WorkTestReport;
	register: Register;
}) {
	const { total, passed } = report;
	return (
		<div className={cn(css.base, css.panel, register === "compact" && css.dense)}>
			<div className={css.bar}>
				<Tests />
				<b>Unit test report</b>
				<span>
					{formatNumber(passed)} of {formatNumber(total)} passed
				</span>
				<Progress count={passed} total={total} label="Tests passed" />
			</div>
			{"suites" in report ? (
				<>
					<div className={css.inset}>
						<Counts counts={report} />
					</div>
					{report.partial && (
						<GitLabAlert variant="info" text="Only some test suites are available." />
					)}
					{report.suites.map((suite, index) => (
						<div key={index} className={css.rule}>
							<bdi className="wrap-anywhere">{suite.name}</bdi>
							<div className={css.row}>
								<span>
									{formatNumber(suite.passed)} of {formatNumber(suite.total)} passed
								</span>
								<Counts counts={suite} />
							</div>
						</div>
					))}
				</>
			) : (
				<ComparedTests report={report} />
			)}
		</div>
	);
}

function ComparedTests({ report }: { report: TestReport }) {
	const { changes, baseline } = report;
	return (
		<>
			{baseline === undefined ? (
				<GitLabAlert
					variant="info"
					text="No test results for the target branch. Only failed tests are shown."
				/>
			) : (
				<div className={css.inset}>
					Compared with <Code text={baseline} />
				</div>
			)}
			{[...new Set(changes.map((item) => item.result))].map((result) => (
				<div key={result} className={css.rule}>
					<b>{outcomes[result]}</b>
					{changes
						.filter((item) => item.result === result)
						.map((item) => (
							<div key={item.file + item.job + item.name} className={css.stack}>
								<div className={css.row}>
									<State
										value={result === "resolved" ? ci.success : ci.failed}
										size={glSize.icon}
									/>
									<bdi className={css.grow}>{item.name}</bdi>
									{item.duration !== undefined && (
										<span className={css.subtle}>{item.duration}</span>
									)}
								</div>
								<div className={css.row}>
									<Code text={item.file} />
									<bdi className={css.link}>{item.job}</bdi>
								</div>
								{item.message !== undefined && (
									<pre className={cn(css.code, css.prose)}>{item.message}</pre>
								)}
							</div>
						))}
				</div>
			))}
		</>
	);
}
