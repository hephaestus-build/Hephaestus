import { cn } from "cn";

import { GitLabAlert } from "@/integrations/gitlab/components/Alert";
import { AvatarStack } from "@/integrations/gitlab/components/AvatarStack";
import { GitLabBreadcrumb } from "@/integrations/gitlab/components/Breadcrumb";
import { Code } from "@/integrations/gitlab/components/Code";
import { Counter } from "@/integrations/gitlab/components/Counter";
import { GitLabDiff } from "@/integrations/gitlab/components/Diff";
import { GitLabLineRange } from "@/integrations/gitlab/components/LineRange";
import { Progress } from "@/integrations/gitlab/components/Progress";
import { GitLabReaction } from "@/integrations/gitlab/components/Reaction";
import { GitLabTabs } from "@/integrations/gitlab/components/Tabs";
import { Timestamp } from "@/integrations/gitlab/components/Timestamp";
import { GitLabIssueBoard } from "@/integrations/gitlab/items/issue/IssueBoard";
import { GitLabIssueDetail } from "@/integrations/gitlab/items/issue/IssueDetail";
import { GitLabIssueList } from "@/integrations/gitlab/items/issue/IssueList";
import { GitLabLinkedItems } from "@/integrations/gitlab/items/issue/LinkedItems";
import { GitLabTaskList } from "@/integrations/gitlab/items/issue/TaskList";
import { GitLabChangedFiles } from "@/integrations/gitlab/items/pull-request/ChangedFiles";
import { GitLabDeployment } from "@/integrations/gitlab/items/pull-request/Deployment";
import { GitLabDeployments } from "@/integrations/gitlab/items/pull-request/Deployments";
import { GitLabDiffStat } from "@/integrations/gitlab/items/pull-request/DiffStat";
import { GitLabReviewers } from "@/integrations/gitlab/items/pull-request/GitLabReviewers";
import { GitLabPipeline } from "@/integrations/gitlab/items/pull-request/Pipeline";
import { GitLabPipelineSummary } from "@/integrations/gitlab/items/pull-request/PipelineSummary";
import { GitLabTestReport } from "@/integrations/gitlab/items/pull-request/TestReport";

import type { Piece } from "@/domain/integrations/contract/define-integration";
import { GitLabPreview, GitLabEvidence } from "@/integrations/gitlab/components/Preview";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { GitLabChanges } from "@/integrations/gitlab/items/pull-request/Changes";
import { GitLabTests } from "@/integrations/gitlab/items/pull-request/Tests";
import {
	example,
	stageFacts,
	planFacts,
	needed,
	piece,
	sources as s,
	threadFacts,
} from "./catalog";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const wide = { wide: true };
export const details = [
	piece(
		"compositions",
		"GL-224",
		"Changes",
		s.changes,
		needed("Changed files, viewed flags and discussion"),
		(r) => (
			<GitLabChanges
				item={x.change}
				files={x.files}
				head={x.original}
				base={x.previous.sha}
				threads={[x.thread]}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-225",
		"Tests",
		s.tests,
		needed("Pipeline test totals, timings and test results per job"),
		(r) => <GitLabTests pipeline={x.failed} report={x.pipelineTests} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-183",
		"Line comment",
		s.changes,
		threadFacts,
		(r) => <GitLabEvidence {...x.evidence} register={r} />,
		wide,
	),

	piece(
		"compositions",
		"GL-226",
		"Deployments",
		s.deployment,
		needed("Environment, deployment history and target branch pipeline"),
		(r) => (
			<GitLabDeployments
				entries={[x.deployment, x.previous]}
				environment="production"
				phase="available"
				pipeline={x.shipped}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-227",
		"Rollback",
		s.deployment,
		needed("Deployment IDs and rollback target"),
		(r) => (
			<GitLabDeployments
				entries={[x.rollback, x.deployment, x.previous]}
				environment="production"
				phase="available"
				register={r}
			/>
		),
		{ ...wide, note: "The rollback creates a new deployment for the earlier commit." },
	),
	piece(
		"compositions",
		"GL-228",
		"Issue boards",
		s.board,
		planFacts,
		(r) => (
			<GitLabIssueBoard
				path={["Harbor", "Catalog", "Issue boards", "Search"]}
				lists={x.lists}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-229",
		"Linked work",
		s.linked,
		planFacts,
		(r) => (
			<GitLabIssueDetail
				item={x.issue}
				goal={x.goal}
				description='A search for "blue sky" returns matches for either word. Quotation marks should keep the words together.'
				tasks={x.tasks}
				links={x.links}
				participants={[x.nia, x.sol, x.remy]}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-230",
		"Production pipeline",
		s.deployment,
		stageFacts,
		(r) => <GitLabPipeline pipeline={x.shipped} register={r} />,
		{ ...wide, note: "Remy ran the blocking manual job in pipeline #1844." },
	),
	piece(
		"compositions",
		"GL-231",
		"Running pipeline",
		s.pipeline,
		stageFacts,
		(r) => (
			<GitLabPreview
				to={x.preview.to}
				register={r}
				facts={{
					...x.preview.facts,
					checks: [
						{
							availability: "AVAILABLE",
							origin: x.preview.to.origin,
							id: "1843",
							kind: "scm.pipeline",
							nativeLabel: "#1843",
							title: "Pipeline",
							noun: { one: "pipeline", many: "pipelines" },
							state: { code: "RUNNING", name: "Running" },
						},
					],
				}}
			/>
		),
		wide,
	),
	piece(
		"people",
		"GL-138",
		"Review in progress",
		s.reviewerSource,
		needed("Current reviewer interaction state"),
		(r) => (
			<GitLabReviewers
				register={r}
				reviewers={[
					{ actor: x.remy, verdict: "REVIEW_STARTED" },
					{ actor: x.sol, verdict: "REQUESTED" },
					{ actor: x.bot, verdict: "REVIEW_FAILED" },
				]}
			/>
		),
	),
	piece("people", "GL-139", "Participants", s.avatar, needed("Full list of participants"), () => (
		<AvatarStack actors={[x.nia, x.remy, x.sol, x.bot]} label="Participants" />
	)),
	piece(
		"evidence",
		"GL-184",
		"Comment on multiple lines",
		s.changes,
		threadFacts,
		(r) => (
			<GitLabEvidence
				register={r}
				to={x.evidence.to}
				facts={{
					...x.evidence.facts,
					evidence: { kind: "comment", diff: x.testDiff, text: x.trailingComment.text },
				}}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-185",
		"Deleted line",
		s.changes,
		threadFacts,
		(r) => (
			<GitLabDiff
				diff={{ ...x.diff, selection: { side: "OLD", startLine: 41, endLine: 41 } }}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-186",
		"Changes between versions",
		s.versions,
		needed("Files and versions"),
		(r) => (
			<GitLabChangedFiles register={r} files={x.files} head={x.original} base={x.previous.sha} />
		),
		wide,
	),
	piece(
		"evidence",
		"GL-187",
		"Unit test report",
		s.tests,
		needed("Test report with baseline"),
		(r) => <GitLabTestReport register={r} report={x.report} />,
		wide,
	),
	piece(
		"evidence",
		"GL-188",
		"Tests without a baseline",
		s.tests,
		needed("Test report and comparison availability"),
		(r) => <GitLabTestReport register={r} report={x.unpaired} />,
		wide,
	),
	piece(
		"evidence",
		"GL-189",
		"Deployment",
		s.deployment,
		needed("Production deployment ID, ref, actor and SHA"),
		(r) => <GitLabDeployment entry={x.deployment} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-190",
		"Linked items",
		s.linked,
		planFacts,
		(r) => <GitLabLinkedItems links={x.links} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-191",
		"Tasks",
		s.work,
		planFacts,
		(r) => <GitLabTaskList items={x.tasks} register={r} />,
		wide,
	),
	piece("evidence", "GL-192", "Issue list", s.board, planFacts, (r) => (
		<GitLabIssueList list={{ title: "Closed", items: [x.related, x.parser] }} register={r} />
	)),
	piece(
		"evidence",
		"GL-193",
		"Post-merge pipeline",
		s.merge,
		stageFacts,
		(r) => <GitLabPipelineSummary pipeline={x.blocked} register={r} />,
		wide,
	),
	piece("brand", "GL-06", "Breadcrumb", s.breadcrumb, example, () => (
		<GitLabBreadcrumb path={["Harbor", "Catalog", "Merge requests", "!42"]} />
	)),
	piece("brand", "GL-07", "Count", s.badge, example, () => (
		<div className={cn(css.base, css.row)}>
			{[0, 1, 18, 1024].map((count) => (
				<Counter count={count} key={count} />
			))}
		</div>
	)),
	piece(
		"brand",
		"GL-08",
		"Tabs",
		s.tabs,
		example,
		() => (
			<GitLabTabs
				active="Changes"
				tabs={[
					{ name: "Overview", count: 3 },
					{ name: "Commits", count: 2 },
					{ name: "Pipelines", count: 2 },
					{ name: "Changes", count: 2 },
				]}
			/>
		),
		wide,
	),
	piece("brand", "GL-09", "Progress bar", s.progress, example, () => (
		<Progress count={17} total={25} label="Closed issues" />
	)),
	piece("references", "GL-158", "Inline code", s.markdown, example, () => (
		<Code text="tokenize(query.trim())" />
	)),
	piece("references", "GL-159", "Line range", s.changes, example, () => (
		<GitLabLineRange selection={x.testDiff.selection} />
	)),
	piece("brand", "GL-240", "Timestamp", s.type, example, () => (
		<span className={css.base}>
			<Timestamp at={x.evidence.facts.at} />
		</span>
	)),
	piece("brand", "GL-241", "Lines added and deleted", s.changes, example, () => (
		<GitLabDiffStat additions={x.change.additions} deletions={x.change.deletions} />
	)),
	piece(
		"brand",
		"GL-242",
		"Alert",
		s.alert,
		example,
		() => (
			<GitLabAlert
				variant="warning"
				title="Merge with caution"
				text="A maintainer bypassed a change request."
			/>
		),
		wide,
	),
	piece("brand", "GL-243", "Emoji reactions", s.discussion, example, () => (
		<div className={cn(css.base, css.row)}>
			<GitLabReaction reaction={{ name: "thumbsup", count: 2, reacted: true }} />
			<GitLabReaction reaction={{ name: "thumbsdown", count: 0 }} />
			<GitLabReaction reaction={{ name: "🎉", count: 1 }} />
		</div>
	)),
] satisfies Piece[];
