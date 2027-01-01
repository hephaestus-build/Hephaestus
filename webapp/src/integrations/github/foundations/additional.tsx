import { cn } from "cn";
import type {
	Availability,
	Piece,
	Section,
} from "@/domain/integrations/contract/define-integration";
import { GitHubAlert } from "@/integrations/github/components/Alert";
import { GitHubBanner } from "@/integrations/github/components/Banner";
import { GitHubBlankslate } from "@/integrations/github/components/Blankslate";
import { GitHubBreadcrumbs } from "@/integrations/github/components/Breadcrumbs";
import { Code } from "@/integrations/github/components/Code";
import { GitHubComment } from "@/integrations/github/components/Comment";
import { Counter } from "@/integrations/github/components/Counter";
import { GitHubDiff, GitHubAnnotation } from "@/integrations/github/components/Diff";
import { GitHubAvatar } from "@/integrations/github/components/Identity";
import { KeyboardShortcut } from "@/integrations/github/components/KeyboardShortcut";
import { Label as Badge } from "@/integrations/github/components/Label";
import { Link } from "@/integrations/github/components/Link";
import { Notification } from "@/integrations/github/components/Notification";
import { Progress } from "@/integrations/github/components/Progress";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { RepositoryLabel } from "@/integrations/github/components/RepositoryLabel";
import { Skeleton } from "@/integrations/github/components/Skeleton";
import { Spinner } from "@/integrations/github/components/Spinner";
import { State } from "@/integrations/github/components/State";
import { pulls, issues } from "@/integrations/github/components/states";
import { Timestamp } from "@/integrations/github/components/Timestamp";
import { GitHubSource, GitHubBinaryFile } from "@/integrations/github/items/file/Source";
import { issueColors } from "@/integrations/github/items/issue/issue-colors";
import { GitHubIssueList } from "@/integrations/github/items/issue/IssueList";
import { GitHubIssueType } from "@/integrations/github/items/issue/IssueType";
import { GitHubChecks } from "@/integrations/github/items/pull-request/Checks";
import { GitHubJob } from "@/integrations/github/items/pull-request/Job";
import { GitHubReviewers, GitHubCheckRun } from "@/integrations/github/items/pull-request/MergeBox";
import { GitHubPullHeader } from "@/integrations/github/items/pull-request/Work";
import { GitHubEnvironment } from "@/integrations/github/items/repository/Environment";
import { GitHubTopic } from "@/integrations/github/items/repository/Topic";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";
import * as f from "./fixtures";
import { metrics } from "./metrics";
import { available, example, needed, id, sources as src } from "./sources";
import {
	ButtonExamples,
	ButtonSizes,
	SearchExample,
	LayoutExample,
	ReviewExample,
	blocks,
	place,
	annotation,
	job,
} from "./Specimens";
import s from "./Primer.module.css";

function sample(
	n: number,
	section: Section,
	label: string,
	source: string,
	availability: Availability,
	render: Piece["render"],
	wide = true,
): Piece {
	return { id: id(n), label, source, availability, render, section, wide };
}
const hunk = needed("The file patch and the reviewed side and line for this commit");
const includes = needed("The check name, job steps, durations and a verified log excerpt");
const reviewers = needed("Requested users, approval state and the authorized review destination");
const environment = needed("Environment, branch, reviewers, decision and review comment");
const source = needed("Verified file text at the selected revision");
const frames = needed("Base and head, commits, tabs and changed files");
const issuesInList = needed("Issue types, applied labels, participants and the search totals");
const labels = ["Task", "Research", "Feature", "Question", "Incident", "Bug", "Design", "Epic"];

export const additional = [
	sample(272, "brand", "Small state labels", src.state, example, (r) => (
		<div className={cn(s.base, s.group)}>
			{[issues.OPEN, issues.CLOSED, pulls.OPEN, pulls.DRAFT, pulls.CLOSED, pulls.MERGED].map(
				(state, i) => (
					<State state={state} key={i} size="small" register={r} />
				),
			)}
		</div>
	)),
	sample(273, "brand", "Button", src.button, example, () => <ButtonExamples />),
	sample(274, "brand", "Button sizes", src.button, example, () => <ButtonSizes />),
	sample(
		275,
		"brand",
		"Counter label",
		src.counter,
		example,
		() => (
			<div className={cn(s.base, s.group)}>
				<Counter count={0} />
				<Counter count={12} />
				<Counter count={1608} variant="primary" />
			</div>
		),
		false,
	),
	sample(276, "brand", "Label", src.badge, example, () => (
		<div className={cn(s.base, s.group)}>
			{(
				[
					"default",
					"primary",
					"secondary",
					"accent",
					"success",
					"attention",
					"danger",
					"done",
				] as const
			).map((tone, i) => (
				<Badge
					key={tone}
					tone={tone}
					size={i % 2 === 0 ? "small" : "large"}
					text={
						["Public", "Owner", "Member", "Contributor", "Verified", "Pending", "Failed", "Done"][
							i
						] ?? tone
					}
				/>
			))}
		</div>
	)),
	sample(277, "brand", "Keyboard shortcuts", src.key, example, () => (
		<div className={cn(s.base, s.group)}>
			<KeyboardShortcut chords={[["g"], ["p"]]} />
			Pull requests <KeyboardShortcut chords={[["Shift", "?"]]} size="small" />
			Shortcuts
		</div>
	)),
	sample(278, "brand", "Inline code", src.writing, example, () => (
		<span className={s.base}>
			Compare <Code text="serviceDay" /> with <Code text="localDate()" />.
		</span>
	)),
	sample(
		279,
		"brand",
		"Relative time",
		src.time,
		available("WorkItemDTO.createdAt and updatedAt"),
		(r) => (
			<div className={cn(s.base, s.group)}>
				{[minutesBefore(0), minutesBefore(13), hoursBefore(2), daysBefore(1), daysBefore(76)].map(
					(at) => (
						<Timestamp key={at.getTime()} at={at} asOf={minutesBefore(0)} register={r} />
					),
				)}
			</div>
		),
	),
	sample(280, "brand", "Progress bar", src.progress, example, () => (
		<div className={cn(s.base, s.stack)}>
			{(["small", "medium", "large"] as const).map((size, i) => (
				<div key={size} className={s.stack}>
					<small className={s.muted}>{i * 2} of 4 files viewed</small>
					<Progress size={size} total={4} value={i * 2} label={`Viewed files · ${size}`} />
				</div>
			))}
		</div>
	)),
	sample(
		281,
		"brand",
		"Spinner",
		src.spinner,
		example,
		() => (
			<div className={cn(s.base, s.group)}>
				<Spinner size="small" label="Checking the branch" />
				<Spinner label="Loading files" />
				<Spinner size="large" label="Loading commits" />
			</div>
		),
		false,
	),
	sample(282, "brand", "Skeleton text", src.skeleton, example, () => (
		<Skeleton avatar label="Loading the pull request" />
	)),
	sample(283, "brand", "Filter labels", src.search, example, () => <SearchExample />),
	sample(284, "brand", "Segmented control", src.segmented, example, () => <LayoutExample />),
	sample(285, "references", "Link", src.link, example, () => (
		<div className={cn(s.base, s.group)}>
			<Link text="Pull request reviews" href={src.review} />
			<Link text="Status checks" href={src.checks} muted />
		</div>
	)),
	sample(
		286,
		"references",
		"Branch name",
		src.branchName,
		needed("Ref.name"),
		() => <GitHubBranch name={f.pull.head} />,
		false,
	),
	sample(
		287,
		"references",
		"Breadcrumbs",
		src.path,
		needed("Confirmed repository visibility, branch and path"),
		(r) => <GitHubBreadcrumbs place={place} register={r} />,
	),
	sample(288, "kinds", "Topics", src.topic, needed("Repository topics"), () => (
		<div className={cn(s.base, s.group)}>
			<GitHubTopic name="ferries" />
			<GitHubTopic name="public-transport" />
			<GitHubTopic name="timetables" />
		</div>
	)),
	sample(289, "kinds", "Issue type colors", src.types, needed("Issue type name and color"), () => (
		<div className={cn(s.base, s.group)}>
			{issueColors.map((color, i) => (
				<GitHubIssueType key={color} type={{ name: labels[i] ?? color, color }} />
			))}
			<GitHubIssueType type={{ name: "Other", color: null }} />
		</div>
	)),
	sample(
		290,
		"kinds",
		"Repository label",
		src.label,
		available("RepositoryInfoDTO.labels[].name and color"),
		() => (
			<div className={cn(s.base, s.group)}>
				<RepositoryLabel label={f.bug} />
				<RepositoryLabel label={f.help} />
				<RepositoryLabel label={f.docs} />
			</div>
		),
	),
	sample(291, "people", "Avatar without a picture", src.avatar, example, () => (
		<div className={cn(s.base, s.group)}>
			{[f.author, f.team, f.bot, f.app].map((actor) => (
				<GitHubAvatar
					key={actor.login}
					actor={{ kind: actor.kind, login: actor.login }}
					size={metrics.large}
				/>
			))}
		</div>
	)),
	sample(292, "people", "Request another review", src.review, reviewers, (r) => (
		<GitHubReviewers
			register={r}
			people={[
				{
					actor: f.reviewer,
					state: "CHANGES_REQUESTED",
					requestReviewUrl: "https://git.harbor.example/harbor-notes/timetable/pull/324",
				},
			]}
		/>
	)),
	sample(293, "people", "No reviews", src.review, example, (r) => (
		<GitHubReviewers people={[]} register={r} />
	)),
	sample(294, "evidence", "Split diff", src.diff, hunk, (r) => (
		<GitHubDiff
			layout="split"
			register={r}
			diff={{ ...f.diff, selection: { side: "OLD", startLine: 42, endLine: 42 }, thread: f.thread }}
		/>
	)),
	sample(295, "evidence", "Original line", src.comment, hunk, (r) => (
		<GitHubDiff
			register={r}
			diff={{
				...f.diff,
				thread: {
					location: f.diff.location,
					anchor: { side: "OLD", line: 42 },
					comments: [
						{
							author: f.reviewer,
							when: "6 hours ago",
							body: "Calendar days lose the 00:20 departure.",
						},
					],
				},
			}}
		/>
	)),
	sample(296, "evidence", "Applied suggestion", src.comment, hunk, (r) => (
		<GitHubDiff register={r} diff={f.corrected} />
	)),
	sample(
		297,
		"evidence",
		"Blame",
		src.files,
		needed("Commit, author and source lines for each blame range"),
		(r) => (
			<GitHubSource register={r} place={place} blocks={blocks} selection={{ start: 42, end: 42 }} />
		),
	),
	sample(298, "evidence", "File excerpt", src.path, source, (r) => (
		<GitHubSource
			register={r}
			place={place}
			blocks={[{ start: 40, lines: blocks.flatMap((block) => block.lines) }]}
			selection={{ start: 41, end: 43 }}
		/>
	)),
	sample(
		299,
		"evidence",
		"Binary file",
		src.files,
		needed("File name and binary content flag"),
		(r) => <GitHubBinaryFile register={r} path="images/route.png" kind="Binary file not shown" />,
	),
	sample(
		300,
		"evidence",
		"Alerts",
		src.writing,
		needed("Parsed Markdown alert type and text"),
		(r) => (
			<div className={cn(s.base, s.stack)}>
				{(["Note", "Tip", "Important", "Warning", "Caution"] as const).map((kind, i) => (
					<GitHubAlert
						register={r}
						kind={kind}
						key={kind}
						body={
							[
								"Times use the port time zone.",
								"Check the printed timetable.",
								"The service day starts at 03:00.",
								"Daylight saving time can change the offset.",
								"Replacing a schedule removes all unpublished trips.",
							][i] ?? ""
						}
					/>
				))}
			</div>
		),
	),
	sample(301, "evidence", "Job steps", src.logs, includes, (r) => (
		<GitHubJob register={r} job={job} />
	)),
	sample(
		302,
		"evidence",
		"Annotations",
		src.annotation,
		needed("Annotation level, check, message and target line"),
		() => (
			<div className={cn(s.base, s.stack)}>
				<GitHubAnnotation annotation={annotation} />
				<GitHubAnnotation
					annotation={{
						...annotation,
						level: "WARNING",
						message: "This case uses the local time zone.",
					}}
				/>
				<GitHubAnnotation
					annotation={{
						...annotation,
						level: "NOTICE",
						message: "This path also runs when the clock changes.",
					}}
				/>
			</div>
		),
	),
	sample(303, "kinds", "Required reviewers", src.environment, environment, (r) => (
		<GitHubEnvironment
			register={r}
			name="production"
			branch="main"
			review={{ state: "WAITING", requested: [f.team, f.maintainer] }}
		/>
	)),
	sample(304, "activities", "Approved deployment", src.environment, environment, (r) => (
		<GitHubEnvironment
			register={r}
			name="production"
			branch="main"
			review={{
				state: "APPROVED",
				reviewer: f.maintainer,
				comment: "The first and last departures match the timetable.",
			}}
		/>
	)),
	sample(305, "activities", "Rejected deployment", src.environment, environment, (r) => (
		<GitHubEnvironment
			register={r}
			name="production"
			branch="main"
			review={{
				state: "REJECTED",
				reviewer: f.maintainer,
				comment: "Wait for the timetable tests to pass.",
			}}
		/>
	)),
	sample(306, "compositions", "Files changed", src.diff, frames, (r) => (
		<ReviewExample register={r} />
	)),
	sample(307, "compositions", "Files changed in split view", src.diff, frames, (r) => (
		<ReviewExample register={r} split />
	)),
	sample(308, "compositions", "Checks tab", src.checks, includes, (r) => (
		<GitHubChecks
			work={f.earlierPull}
			run={f.workflow}
			earlierRevision
			job={job}
			annotations={[annotation]}
			register={r}
		/>
	)),
	sample(309, "compositions", "Issue list", src.issue, issuesInList, (r) => (
		<GitHubIssueList
			place={{ repository: f.repository }}
			items={[f.issue, f.subIssues[2]]}
			open={2}
			closed={2}
			register={r}
		/>
	)),
	sample(310, "compositions", "No results", src.blank, example, (r) => (
		<GitHubIssueList
			place={{ repository: f.repository }}
			items={[]}
			open={0}
			closed={0}
			register={r}
		/>
	)),
	sample(311, "compositions", "Merged pull request", src.pull, frames, (r) => (
		<GitHubPullHeader work={f.merged} register={r} />
	)),
	sample(312, "compositions", "Banners", src.banner, example, (r) => (
		<div className={cn(s.base, s.stack)}>
			{(["info", "warning", "critical", "success"] as const).map((tone, i) => (
				<GitHubBanner
					key={tone}
					tone={tone}
					register={r}
					title={
						[
							"Only members can comment.",
							"This branch is out of date.",
							"The check failed.",
							"The changes were merged.",
						][i] ?? ""
					}
				/>
			))}
		</div>
	)),
	sample(313, "compositions", "Private repository", src.blank, example, (r) => (
		<GitHubBlankslate kind="private" title="Repository unavailable" register={r} />
	)),
	sample(314, "compositions", "Failed read", src.blank, example, (r) => (
		<GitHubBlankslate
			kind="failed"
			title="Couldn’t load the pull request"
			detail="Try again later."
			register={r}
		/>
	)),
	sample(315, "compositions", "Draft pull request", src.stage, frames, (r) => (
		<GitHubPullHeader work={f.draft} register={r} />
	)),
	sample(
		316,
		"evidence",
		"Expected",
		src.checks,
		needed("Required check and its expected status"),
		(r) => (
			<GitHubCheckRun
				register={r}
				run={{ name: "CI / timetable", required: true, state: "EXPECTED" }}
			/>
		),
	),
	sample(
		317,
		"evidence",
		"Edited comment",
		src.comment,
		needed("Edited comment text and author"),
		(r) => <GitHubComment register={r} comment={f.comment} />,
	),
	sample(
		318,
		"activities",
		"Review request in the inbox",
		src.inbox,
		needed("Notification subject, reason, unread flag and update time"),
		(r) => <Notification item={f.inbox[0]} register={r} />,
	),
] satisfies Piece[];
