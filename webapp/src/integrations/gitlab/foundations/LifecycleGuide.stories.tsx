import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { GitLabTimeline } from "@/integrations/gitlab/components/Activity";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { Code } from "@/integrations/gitlab/components/Code";
import { GitLabIdentity } from "@/integrations/gitlab/components/Identity";
import { Label as IssueLabel } from "@/integrations/gitlab/components/Label";
import { Link } from "@/integrations/gitlab/components/Link";
import { NativePreview, NativeEvidence } from "@/integrations/gitlab/components/Preview";
import { GitLabReaction } from "@/integrations/gitlab/components/Reaction";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { mergeRequest, review } from "@/integrations/gitlab/components/states";
import { board } from "@/integrations/gitlab/foundations/Lifecycle/board";
import { sources } from "@/integrations/gitlab/foundations/Lifecycle/catalog";
import * as x from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GitLabPipeline, GitLabStages } from "@/integrations/gitlab/items/pull-request/Pipeline";
import { GitLabThread, GitLabRules } from "@/integrations/gitlab/items/pull-request/Review";
import { GitLabMergeRequest, GitLabPlan } from "@/integrations/gitlab/items/pull-request/Work";
import { checkBoard } from "@/stories/integrations/contrast";
import { ProviderBoard } from "@/stories/integrations/ProviderBoard";
import { FoundationPair as Pair } from "./FoundationPair";
import css from "./Colors.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

/** Follow issue #87 through review, merge and deployment in both native and compact views. */
const meta = preview.meta({
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Follow issue #87 through review, merge and deployment in both native and compact views.",
			},
		},
	},
});
export const Board = meta.story({
	render: () => <ProviderBoard board={board} />,
	play: checkBoard,
});

export const WorkAndState = meta.story({ render: () => <WorkAndStateGuide /> });

export const MergeBlocked = meta.story({
	render: () => <GitLabMergeRequest item={x.underReview} register="native" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/4 checks failed/u)).toBeVisible();
		await expect(canvas.getByText("1 approval rule left")).toBeVisible();
		await expect(canvas.getByText("Optional")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: /^(?:Merge|Approve|Rebase|Retry)$/u }),
		).toBeNull();
	},
});

export const OneReviewerMeetsTwoRules = meta.story({
	render: () => (
		<GitLabRules
			register="native"
			rules={[
				{ name: "Search", approvedBy: [x.sol], required: 1 },
				{ name: "Quality", approvedBy: [x.sol], required: 1 },
			]}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("All required approvals given")).toBeVisible();
		await expect(canvas.getAllByText("1 of 1")).toHaveLength(2);
	},
});

export const OptionalManualJob = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <GitLabPipeline pipeline={x.passed} register="native" />,
	play: async ({ canvas }) => {
		const graph = within(canvas.getByRole("list", { name: "Jobs by stage" }));
		await expect(graph.getByRole("img", { name: "Manual" })).toBeVisible();
		await expect(canvas.getByText("Passed")).toBeVisible();
		await expect(canvas.queryByText("Blocked")).toBeNull();
	},
});

export const BlockingManualJob = meta.story({
	render: () => <GitLabPipeline pipeline={x.blocked} register="compact" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Blocked")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Manual" })).toBeVisible();
	},
});

export const ResolvedDiscussion = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	render: () => <GitLabThread thread={x.resolved} register="native" />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("1 reply")).toBeVisible();
		await expect(canvas.getByText("Resolved")).toBeVisible();
		await expect(canvas.queryByText("Open thread")).toBeNull();
		await expect(canvas.getByText("Suggested change")).not.toBeVisible();
		const summary = canvas.getByText(/started a thread/u);
		await userEvent.click(summary);
		await expect(canvas.getByText(x.reply.text)).toBeVisible();
		await expect(canvas.getByText("Applied")).toBeVisible();
		await userEvent.click(summary);
		await expect(canvas.getByText(x.reply.text)).not.toBeVisible();
	},
});

export const EpicWithIssues = meta.story({
	render: () => <GitLabPlan item={x.goal} items={[x.issue, x.related]} register="native" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Epic &5/u)).toBeVisible();
		await expect(canvas.getByText("1 of 2 closed")).toBeVisible();
		await expect(canvas.getByText("harbor/catalog#87")).toBeVisible();
	},
});
export const IssueWithoutChildren = meta.story({
	render: () => <GitLabPlan item={x.issue} items={[]} register="compact" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("0")).toBeVisible();
		await expect(canvas.queryByText(/of 0 closed/u)).toBeNull();
	},
});

export const SearchFix = meta.story({
	render: () => <GitLabTimeline events={x.timeline} register="native" />,
});
export const CompactSearchFix = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <GitLabTimeline events={x.timeline} register="compact" />,
});

export const SharedPreview = meta.story({ render: () => <NativePreview {...x.preview} /> });
export const UnknownAndUnavailable = meta.story({
	render: () => (
		<NativePreview
			to={{
				...x.preview.to,
				path: "private/catalog",
				place: { availability: "UNAVAILABLE" },
				state: { code: "NEW_STATE", name: "Waiting for translation" },
			}}
			facts={{ checks: [{ availability: "UNAVAILABLE" }] }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Waiting for translation")).toBeVisible();
		await expect(canvas.queryByText("Open")).toBeNull();
		await expect(canvas.queryByText("private/catalog")).toBeNull();
		await expect(canvas.getAllByText("Unavailable")).toHaveLength(2);
	},
});

export const RemovedEvidence = meta.story({
	render: () => (
		<NativeEvidence
			to={{ ...x.preview.to, availability: "REMOVED" }}
			facts={{ evidence: { kind: "comment", text: "A removed note" } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("A removed note")).toBeNull();
	},
});

export const DiffWithOffsets = meta.story({
	render: () => (
		<NativeEvidence
			to={x.preview.to}
			facts={{ evidence: { kind: "diff", text: "@@ -23,2 +18,3 @@\n keep\n-old\n+one\n+two" } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("24")).toBeVisible();
		await expect(canvas.getByText("20")).toBeVisible();
		await expect(canvas.queryByText("25")).toBeNull();
	},
});

export const ExcerptWithoutOffsets = meta.story({
	render: () => (
		<NativeEvidence
			to={x.preview.to}
			facts={{ evidence: { kind: "diff", text: " keep\n-removed\n+added" } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("+added")).toBeVisible();
		await expect(canvas.queryByText("1")).toBeNull();
	},
});

export const LogLines = meta.story({
	render: () => (
		<NativeEvidence
			to={x.preview.to}
			facts={{ evidence: { kind: "log", location: "search:unit", text: x.log.text } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("ERROR: Job failed: exit code 1")).toBeVisible();
		await expect(canvas.queryByText("1")).toBeNull();
	},
});

export const CommentAsText = meta.story({
	render: () => (
		<NativeEvidence
			to={x.preview.to}
			facts={{ evidence: { kind: "comment", text: "Keep <mark>blue sky</mark> together." } }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Keep <mark>blue sky</mark> together.")).toBeVisible();
	},
});

export const NestedLabelScope = meta.story({
	render: () => (
		<IssueLabel label={{ name: "search::index::blocked", color: "invalid" }} register="native" />
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("search::index")).toBeVisible();
		await expect(canvas.getByText("blocked")).toBeVisible();
	},
});

export const PostMergePipeline = meta.story({
	render: () => <GitLabMergeRequest item={x.merged} register="native" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("#1843")).toBeVisible();
		await expect(canvas.getByText("#1844")).toBeVisible();
		await expect(canvas.getByText(/waiting for manual action/iu)).toBeVisible();
		await expect(canvas.getAllByText(x.blocked.sha)).toHaveLength(2);
	},
});
export const ResolvedEvidence = meta.story({
	render: () => <GitLabThread thread={x.resolved} register="native" expanded />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Applied")).toBeVisible();
		await expect(canvas.getByText("Resolved")).toBeVisible();
		await expect(canvas.getAllByText("41")).toHaveLength(4);
	},
});
export const MissingAuthor = meta.story({
	render: () => (
		<NativeEvidence
			to={x.preview.to}
			facts={{
				...x.evidence.facts,
				people: [
					{
						role: { code: "COMMENT_AUTHOR", name: "Author" },
						person: { availability: "UNAVAILABLE" },
					},
				],
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unavailable")).toBeVisible();
		await expect(canvas.queryByText("@remy")).toBeNull();
		await expect(canvas.getByText("+41")).toBeVisible();
	},
});

function WorkAndStateGuide() {
	return (
		<div className={docs.page}>
			<p>
				Use a short reference when the project is clear. Use a full path across projects. Show the
				thread, patch or pipeline when a reader needs to check a claim.
			</p>
			<section className={docs.block}>
				<h2>Work and state</h2>
				<p>
					GitLab gives each item a number in its project or group. Use <Code text="!" /> for a merge
					request and <Code text="#" /> for an issue. Use <Code text="&" /> for an epic. Keep the
					reviewer’s decision separate from the state of the merge request.
				</p>
				<Pair>
					<div>
						<div className={css.row}>
							<GitLabReference
								register="native"
								value={{ kind: "epic", iid: x.goal.iid, path: "harbor" }}
							/>
							<GitLabReference register="native" value={{ kind: "issue", iid: x.issue.iid }} />
							<GitLabReference
								register="native"
								value={{ kind: "mergeRequest", iid: x.change.iid, path: x.path }}
							/>
						</div>
						<div className={css.row}>
							{Object.values(mergeRequest).map((value) => (
								<Badge key={value.label} value={value} register="native" textOnly />
							))}
						</div>
						<GitLabIdentity actor={x.remy} register="native" />
						<div className={css.row}>
							{Object.values(review).map((value) => (
								<Badge key={value.label} value={value} register="compact" />
							))}
						</div>
						<div className={css.row}>
							<GitLabStages stages={x.running.stages} register="native" />
							<IssueLabel label={x.priority} register="native" />
							<GitLabReaction reaction={{ name: "thumbsup", count: 2, reacted: true }} />
						</div>
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Sources</h2>
				<div className={docs.links}>
					<Link href={sources.markdown}>References</Link>
					<Link href={sources.reviewerSource}>Reviewer states</Link>
					<Link href={sources.mergePreview}>Merge request preview</Link>
					<Link href={sources.workPreview}>Work item preview</Link>
					<Link href={sources.listRow}>Work rows</Link>
					<Link href={sources.pipelineSummary}>Pipeline summary</Link>
					<Link href={sources.testSummary}>Test summary</Link>
				</div>
			</section>
		</div>
	);
}
