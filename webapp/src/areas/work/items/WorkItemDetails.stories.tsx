import { expect, fn, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { GitHubDetail, GitLabDetail } from "@/api/types.gen";
import { WorkHistory } from "@/areas/work/activity/WorkHistory";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import {
	Drawer,
	DrawerContent,
	DrawerHeader,
	DrawerTitle,
	DrawerBody,
} from "@/components/ui/drawer";
import { CitationEvidence } from "@/integrations/citations/CitationEvidence";
import { WorkContent as GitHubContent } from "@/integrations/github/components/WorkContent";
import { FilesChanged } from "@/integrations/github/components/WorkContent.stories";
import { WorkContent, type WorkContentProps } from "@/integrations/gitlab/components/WorkContent";
import { Changes, Reviewers } from "@/integrations/gitlab/components/WorkContent.stories";
import { sam } from "@/integrations/items/token-examples";
import { isAvailableReference } from "@/lib/item-reference";
import { withPageBehind, withStandardPage } from "@/stories/decorators";
import { issue, merge, pull, review, thread } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow, expectNoPanelOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { WorkItemDetails, type WorkItemState } from "./WorkItemDetails";

const events = [
	{ kind: "PULL_REQUEST_MERGED", occurredAt: minutesBefore(8) },
	{
		kind: "REVIEW_APPROVED",
		occurredAt: minutesBefore(11),
		actor: exampleReference({
			provider: merge.origin.provider,
			kind: "person",
			id: "56",
			title: "Lina Hoff",
			sourceKey: merge.origin.sourceKey,
		}),
		text: "I tried a reload with two waypoints. Both stayed on the map.",
	},
	{ kind: "PULL_REQUEST_OPENED", occurredAt: minutesBefore(47) },
];
const detail = {
	discussions: { partial: false, threads: [] },
	work: {
		id: 18,
		type: "PULL_REQUEST",
		state: "MERGED",
		isDraft: false,
		reference: merge,
		author: { id: 7, login: "sam-l", reference: { ...sam, title: "Sam Lee" } },
		createdAt: minutesBefore(47),
		updatedAt: minutesBefore(8),
		reviewDecision: "APPROVED",
	},
	sourceBranch: "routes/restore-on-reload",
	targetBranch: "main",
	pipelineStatus: "success",
	labels: [
		{
			id: 1,
			color: "6941ab",
			reference: exampleReference({
				...merge.origin,
				id: "1",
				kind: "scm.label",
				title: "type::bug",
			}),
		},
	],
	body: "A reload used to clear the map. The editor now reads the route ID from the address and restores each stop in order.",
} satisfies WorkContentProps["detail"];

const ready = {
	status: "ready",
	reference: merge,
	work: detail.work,
	content: (afterSummary) => <WorkContent detail={detail} level={2} afterSummary={afterSummary} />,
	asOf: minutesBefore(7),
	revision: "7b398e1aedca01a839b286373166cb00c9acc123",
	history: <WorkHistory provider={merge.origin.provider} events={events} />,
	review: {
		recordedAt: minutesBefore(18),
		counts: { NOT_MET: 1, MET: 1 },
		results: [
			{
				resultId: "10",
				practiceName: "Describe the change",
				outcome: "MET",
				explanation: "The description tells the reader how to reproduce the lost route.",
			},
			{
				resultId: "11",
				practiceName: "Test the reported problem",
				outcome: "NOT_MET",
				explanation:
					"The test covers the first load. Reload the page and check that both waypoints stay on the map.",
			},
		],
		link: <a href="#review" />,
	},
	links: [
		{
			label: "Closes",
			reference: {
				...issue,
				origin: merge.origin,
				place: merge.place,
				url: undefined,
				state: { code: "CLOSED", name: "Closed" },
			},
			link: <a href="#4101" />,
		},
		{ label: "Includes", reference: review, link: <a href="#2301" /> },
	],
} satisfies WorkItemState;

const meta = preview.meta({
	component: WorkItemDetails,
	parameters: { layout: "fullscreen" },
	args: {
		state: ready,
		frame: { back: <PageBackLink onClick={fn()}>Back to Work</PageBackLink> },
	},
	decorators: [withStandardPage],
	tags: ["page"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: /Keep the route after a reload !18/u }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in GitLab/u })).toHaveAttribute(
			"href",
			merge.url,
		);
		await expect(canvas.getByRole("link", { name: /Closes.*#41/u })).toHaveAttribute(
			"href",
			"#4101",
		);
		// Both the state badge and the last event describe the merge.
		await waitFor(async () => {
			await expect(canvas.getAllByText("Merged")).toHaveLength(2);
		});
		const summary = canvas.getByText("routes/restore-on-reload");
		const reviewHeading = canvas.getByRole("heading", { name: "Review" });
		await expect(summary).toAppearBefore(reviewHeading);
		await expect(reviewHeading).toAppearBefore(
			canvas.getByRole("heading", { name: "Description" }),
		);
		const history = canvas.getByRole("heading", { name: "History" });
		await expect(canvas.getByRole("heading", { name: "Description", level: 2 })).toAppearBefore(
			history,
		);
		await expect(canvas.getByText("Lina Hoff")).toBeVisible();
		await expect(canvas.getByText(/I tried a reload/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Review" })).toAppearBefore(history);
		await expect(canvas.getByText("7b398e1")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy commit hash" })).toBeVisible();
		const findings = within(canvas.getByRole("list", { name: "Practice results" }));
		const problem = findings.getByText("Test the reported problem").closest("li");
		await expect(problem).toHaveTextContent(/Not met.*Reload the page and check/u);
		const linked = canvas.getByRole("heading", { name: "Linked work" });
		await expect(linked).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Review" })).toAppearBefore(linked);
		await expect(canvas.queryByRole("list", { name: "Observations in this review" })).toBeNull();
		await expect(canvas.getByText("Not met")).toBeVisible();
		const sidebar = canvas.getByRole("complementary", { name: "Work details" });
		await expect(sidebar).toContainElement(linked);
		if (window.matchMedia("(min-width: 1024px)").matches) {
			await expect(sidebar.getBoundingClientRect().left).toBeGreaterThan(
				reviewHeading.getBoundingClientRect().right,
			);
		}
		await expect(canvas.getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			"#review",
		);
	},
});

export const Empty = meta.story({
	args: {
		state: {
			...ready,
			reference: pull,
			work: undefined,
			content: undefined,
			links: [],
			review: undefined,
			revision: undefined,
			history: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Linked work")).toBeNull();
		await expect(canvas.queryByText("Review")).toBeNull();
		await expect(canvas.queryByRole("link", { name: "Open review" })).toBeNull();
		await expect(canvas.queryByText("History")).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Thread" })).toBeNull();
		await expect(canvas.getByRole("link", { name: /Open in GitHub/u })).toHaveAttribute(
			"href",
			pull.url,
		);
	},
});

export const EarlierActivity = meta.story({
	args: {
		state: {
			...ready,
			history: <WorkHistory provider={merge.origin.provider} events={events} omitted={8} />,
			review: undefined,
			links: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("8 earlier events omitted")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Practice results" })).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

const onRetry = fn();
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const InDrawer = meta.story({
	tags: ["!page", "drawer-level"],
	parameters: { docs: isolatedDocs },
	decorators: [withPageBehind],
	render: ({ state }) => (
		<Drawer open swipeDirection="right">
			<DrawerContent size="detail">
				<DrawerHeader>
					<DrawerTitle>Work</DrawerTitle>
				</DrawerHeader>
				<DrawerBody>
					<WorkItemDetails
						state={
							state.status === "ready"
								? {
										...state,
										content: (afterSummary) => (
											<WorkContent detail={detail} level={3} afterSummary={afterSummary} />
										),
									}
								: state
						}
						frame="panel"
					/>
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	),
	play: async () => {
		const panel = await settledDrawerPanel();
		await expectNoPanelOverflow(panel);
		await expect(
			within(panel).getByRole("heading", { level: 3, name: "Description" }),
		).toBeVisible();
		await expect(within(panel).getByRole("heading", { level: 3, name: "Review" })).toBeVisible();
		await expect(within(panel).getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			"#review",
		);
	},
});

const stamp = (minutes: number) => (minutesBefore(minutes).getTime() / 1000).toFixed(6);
const part = {
	status: "ready",
	reference: { ...thread, url: undefined },
	asOf: minutesBefore(1),
	links: [],
	discussion: {
		threadTs: stamp(19),
		partial: true,
		messages: [
			{
				ts: stamp(17),
				url: "https://acme.slack.com/archives/C123/p1760000000000017",
				sentAt: minutesBefore(17),
				reply: true,
				edited: true,
				author: "Kim",
				text: "The last stop disappears when I reload the map.",
				details: {
					observedAt: minutesBefore(2),
					reactions: { eyes: 2 },
					files: [{ type: "png", bytes: 860 }],
				},
			},
			{
				ts: stamp(16),
				sentAt: minutesBefore(16),
				reply: true,
				edited: false,
				author: "Ali",
				text: "I can reproduce it offline.",
			},
		],
	},
} satisfies WorkItemState;

export const PartialDiscussion = meta.story({
	args: { state: part },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const messages = await canvas.findByRole("region", { name: "Thread" }, { timeout: 3000 });
		await expect(within(messages).getByText("This is part of the thread.")).toBeVisible();
		await expect(canvas.getByText("Kim")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /Open in Slack/u })).toBeNull();
		await expect(canvas.getByText("I can reproduce it offline.")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "eyes" })).toBeVisible();
		await expect(canvas.getByText("860 bytes · png")).toBeVisible();
		await expect(canvas.queryByText("Review")).toBeNull();
		await expectNoPageOverflow();
	},
});

const firstMessage = "https://acme.slack.com/archives/C123/p1760000000000019";
export const ThreadLink = meta.story({
	args: {
		state: {
			...part,
			discussion: {
				...part.discussion,
				partial: false,
				messages: [
					{
						ts: part.discussion.threadTs,
						sentAt: minutesBefore(19),
						reply: false,
						edited: false,
						author: "Sam Rivera",
						text: "Can you check the map?",
						url: firstMessage,
					},
					...part.discussion.messages,
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Open in Slack/u })).toHaveAttribute(
			"href",
			firstMessage,
		);
	},
});

export const StaffReview = meta.story({
	args: {
		state: {
			...ready,
			review: {
				...ready.review,
				reviewedPerson: { id: "17", displayName: "Sam Rivera" },
				results: undefined,
				link: <a href="#reviews" />,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Review of Sam Rivera’s work" }),
		).toAppearBefore(canvas.getByRole("heading", { name: "Description" }));
		await expect(canvas.queryByText("Review")).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Practice results" })).toBeNull();
		await expect(
			canvas.getByRole("list", { name: "Observations in this review" }),
		).toHaveTextContent("1 not met");
	},
});

function reviewedChange(
	change: GitHubDetail | GitLabDetail,
	line: number,
	finding: string,
	version?: string,
) {
	const { work, changes, discussions } = change;
	const { reference } = work;
	const file = changes?.files[0];
	const selected = file?.lines.find((row) => row.newLine === line);
	const author = work.author?.reference;
	if (
		!isAvailableReference(reference) ||
		!file ||
		!selected ||
		!isAvailableReference(author) ||
		!work.createdAt
	) {
		throw new Error("The example needs an author and a cited line in the first file.");
	}
	const location = { path: file.path, startLine: line, endLine: line, side: "NEW" };
	const citation = {
		...location,
		sourceKind: "scm.pull-request.diff",
		sourcePath: null,
		quote: selected.text,
		commit: version ?? changes.headSha,
		verification: null,
		piece: {
			...location,
			kind: "DIFF" as const,
			source: reference,
			version: version ?? changes.headSha,
			url: file.url,
			lines: file.lines,
			hunk: "",
			omissions: [],
		},
	};
	const Content = reference.origin.provider === "GITHUB" ? GitHubContent : WorkContent;
	return {
		status: "ready",
		reference,
		work,
		asOf: minutesBefore(1),
		revision: changes.headSha === change.headSha ? undefined : changes.headSha,
		links: [],
		content: (afterSummary) => <Content level={2} detail={change} afterSummary={afterSummary} />,
		history: (
			<WorkHistory
				provider={reference.origin.provider}
				discussions={discussions}
				events={[{ kind: "PULL_REQUEST_OPENED", actor: author, occurredAt: work.createdAt }]}
			/>
		),
		review: {
			recordedAt: minutesBefore(2),
			counts: { NOT_MET: 1 },
			link: <a href="#review" />,
			results: [
				{
					resultId: "12",
					practiceName: "Handle errors",
					outcome: "NOT_MET",
					evidence: (
						<CitationEvidence reference={reference} citations={[citation]}>
							<p>{finding}</p>
						</CitationEvidence>
					),
				},
			],
		},
	} satisfies WorkItemState;
}

const saveFinding =
	"Show what happens if saving fails. Can the rider try again without entering the stops a second time?";
export const ReviewedPullRequest = meta.story({
	args: { state: reviewedChange(FilesChanged.composed.args.detail, 24, saveFinding) },
	play: async ({ canvas }) => {
		const evidence = within(canvas.getByRole("list", { name: "Practice results" }));
		const jump = await evidence.findByRole("link", { name: /route.ts:24/u });
		await expect(evidence.queryByText(saveFinding)).toBeNull();
		const files = canvas.getByRole("region", { name: "Files changed" });
		await expect(files).toHaveTextContent(/save\(stops\);.*Can we save an empty route/u);
		const note = within(files).getByText(saveFinding);
		const target = jump.getAttribute("href")?.slice(1) ?? "";
		await expect(jump.ownerDocument.getElementById(target)).toContainElement(note);
	},
});

export const EarlierCommit = meta.story({
	args: { state: reviewedChange(FilesChanged.composed.args.detail, 24, saveFinding, "1aa74c3") },
	play: async ({ canvas }) => {
		const evidence = within(canvas.getByRole("list", { name: "Practice results" }));
		await expect(await evidence.findByText("Selected new line")).toAppearBefore(
			evidence.getByText(saveFinding),
		);
		await expect(
			evidence.getByRole("link", { name: /route.ts:24/u }).getAttribute("href"),
		).not.toMatch(/^#/u);
		await expect(
			within(canvas.getByRole("region", { name: "Files changed" })).queryByText(saveFinding),
		).toBeNull();
	},
});

const reloadFinding =
	"What happens if the reload fails? Keep the last copy until the new one arrives.";
const gitLab = Changes.composed.args.detail;
export const ReviewedMergeRequest = meta.story({
	args: {
		state: reviewedChange(
			{
				...gitLab,
				work: Reviewers.composed.args.detail.work,
				changedFiles: 1,
				additions: 1,
				deletions: 1,
			},
			17,
			reloadFinding,
		),
	},
	play: async ({ canvas }) => {
		const evidence = within(canvas.getByRole("list", { name: "Practice results" }));
		await expect(await evidence.findByRole("link", { name: /load-route.ts:17/u })).toBeVisible();
		const files = canvas.getByRole("region", { name: "Files changed" });
		await expect(within(files).getByText(reloadFinding)).toBeVisible();
		await expect(canvas.getAllByText(reloadFinding)).toHaveLength(1);
	},
});
