import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { EvidencePiece, GitHubDetail, GitLabDetail } from "@/api/types.gen";
import { WorkHistory } from "@/areas/context/items/activity/WorkHistory";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import {
	Drawer,
	DrawerContent,
	DrawerHeader,
	DrawerTitle,
	DrawerBody,
} from "@/components/ui/drawer";
import { CitationEvidence } from "@/domain/evidence/CitationEvidence";
import { EvidenceExcerpt } from "@/domain/evidence/EvidenceFrame";
import type { Artwork } from "@/domain/integrations/contract/define-integration";
import { ItemPartReview, ItemReview, type ItemReviewData } from "@/domain/items/ItemReview";
import { merge } from "@/domain/items/token-fixtures";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { boardPage } from "@/integrations/figma/components/work-fixtures";
import { ownBoard } from "@/integrations/figma/items/board/own-board";
import { adapter as github } from "@/integrations/github/artwork";
import { pullRequestDetail as pullDetail } from "@/integrations/github/components/work-fixtures";
import { adapter as gitlab } from "@/integrations/gitlab/artwork";
import { mergeRequestDetail as detail } from "@/integrations/gitlab/components/work-fixtures";
import { documentPage } from "@/integrations/outline/components/work-fixtures";
import { ownDocument } from "@/integrations/outline/items/document/own-document";
import { ownThread } from "@/integrations/slack/items/thread/own-thread";
import { threadPage } from "@/integrations/slack/items/thread/work-fixtures";
import { withPageBehind, withStandardPage } from "@/stories/decorators";
import { issue, pull } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow, expectNoPanelOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { WorkItemDetails, type WorkItemState } from "./WorkItemDetails";

type ReviewedItem = Omit<Extract<WorkItemState, { status: "ready" }>, "review"> & {
	review?: ItemReviewData;
};

/** The review as the route gives it: whole, or only its evidence on the open part. */
function withReview(
	{ review, ...item }: ReviewedItem,
	{ level = 2, partOnly = false }: { level?: 2 | 3; partOnly?: boolean } = {},
): WorkItemState {
	const { reference } = item;
	let panel;
	if (review) {
		panel = partOnly ? (
			<ItemPartReview review={review} reference={reference} />
		) : (
			<ItemReview review={review} level={level} reference={reference} />
		);
	}
	return { ...item, review: panel };
}

const asOf = minutesBefore(1);
const events = [
	{
		kind: "REVIEW_APPROVED",
		occurredAt: minutesBefore(11),
		actor: exampleReference({ ...merge.origin, kind: "person", id: "42", title: "Nia Vale" }),
		text: "I tried a reload with two waypoints. Both stayed on the map.",
	},
	{ kind: "PULL_REQUEST_OPENED", occurredAt: detail.work.createdAt },
];

function nativeChange(change: GitHubDetail | GitLabDetail, level: 2 | 3) {
	const { reference } = change.work;
	if (!isAvailableReference(reference)) {
		throw new Error("The example needs an available item.");
	}
	const response = {
		item: { id: "18", kind: reference.kind, reference },
		revision: change.headSha,
		asOf,
		history: events,
		relations: [],
	};
	const hub = reference.origin.provider === "GITHUB";
	const host: Artwork = hub ? github : gitlab;
	return host.workDetail?.(
		hub ? { ...response, github: change } : { ...response, gitlab: change },
		level,
	);
}

const ready = {
	status: "ready",
	reference: merge,
	...nativeChange(detail, 2),
	asOf,
	history: (
		<WorkHistory
			provider={merge.origin.provider}
			events={events}
			discussions={detail.discussions}
		/>
	),
	review: {
		recordedAt: minutesBefore(18),
		counts: { NOT_MET: 1, MET: 1 },
		checks: [
			{
				checkId: "10",
				practiceName: "Describe the change",
				outcome: "MET",
				explanation: "The description tells the reader how to reproduce the lost route.",
			},
			{
				checkId: "11",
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
	],
} satisfies ReviewedItem;

const meta = preview.meta({
	component: WorkItemDetails,
	parameters: { layout: "fullscreen" },
	args: {
		state: withReview(ready),
		frame: { back: <PageBackLink onClick={fn()}>Back to Work</PageBackLink> },
	},
	decorators: [withStandardPage],
	tags: ["page"],
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			await canvas.findByRole(
				"heading",
				{ name: /Keep the route after a reload/u, level: 1 },
				{ timeout: 5000 },
			),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in GitLab/u })).toHaveAttribute(
			"href",
			merge.url,
		);
		await expect(canvas.getByRole("link", { name: /Closes.*#41/u })).toHaveAttribute(
			"href",
			"#4101",
		);
		const reviewHeading = await canvas.findByRole(
			"heading",
			{ name: "Hephaestus review" },
			{ timeout: 5000 },
		);
		await expect(canvas.getByText("routes/restore-on-reload")).toAppearBefore(reviewHeading);
		await expect(await canvas.findByRole("heading", { name: "Test plan" })).toBeVisible();
		const findings = within(
			await canvas.findByRole("list", { name: "Practice checks" }, { timeout: 5000 }),
		);
		const problem = findings.getByText("Test the reported problem").closest("li");
		await expect(problem).toHaveTextContent(/Not met.*Reload the page and check/u);
		await expect(canvas.queryByRole("list", { name: "Practice checks in this review" })).toBeNull();
		await expect(canvas.getByText("Not met")).toBeVisible();
		const toggle = canvas.getByRole("button", { name: "1 practice met" });
		await expect(problem).toAppearBefore(toggle);
		await expect(canvas.queryByText("Describe the change")).toBeNull();
		await userEvent.click(toggle);
		await expect(await canvas.findByText("Describe the change")).toBeVisible();
		await userEvent.click(toggle);
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
		const sidebar = canvas.getByRole("complementary");
		await expect(sidebar).toContainElement(canvas.getByRole("link", { name: /Closes.*#41/u }));
		if (window.matchMedia("(min-width: 1024px)").matches) {
			await expect(sidebar.getBoundingClientRect().top).toBeGreaterThan(
				reviewHeading.getBoundingClientRect().bottom,
			);
		}
		await expectNoPageOverflow();
		await expect(canvas.getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			"#review",
		);
		await expect(canvas.queryByText(/^As of /u)).toBeNull();
	},
});

export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			reference: pull,
			asOf,
			links: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Linked work")).toBeNull();
		await expect(canvas.queryByText("Hephaestus review")).toBeNull();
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
			history: (
				<WorkHistory
					provider={merge.origin.provider}
					events={events}
					earlier={{ hasMore: true, onLoadMore: fn() }}
				/>
			),
			review: undefined,
			links: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Show earlier" })).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Practice checks" })).toBeNull();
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
	render: () => (
		<Drawer open swipeDirection="right">
			<DrawerContent size="detail">
				<DrawerHeader>
					<DrawerTitle>Work</DrawerTitle>
				</DrawerHeader>
				<DrawerBody>
					<WorkItemDetails
						state={withReview({ ...ready, ...nativeChange(detail, 3) }, { level: 3 })}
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
			within(panel).getByRole("heading", { level: 2, name: /Keep the route after a reload/u }),
		).toBeVisible();
		await expect(
			within(panel).getByRole("heading", { level: 3, name: "Hephaestus review" }),
		).toBeVisible();
		await expect(within(panel).getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			"#review",
		);
	},
});

function reviewWithFinding(piece: EvidencePiece, explanation: string) {
	return {
		recordedAt: minutesBefore(23),
		counts: { NOT_MET: 1 },
		link: <a href="#review" />,
		checks: [
			{
				checkId: "13",
				practiceName: "Name the next step",
				outcome: "NOT_MET",
				evidence: (
					<EvidenceExcerpt state={{ status: "ready", piece }}>
						<p>{explanation}</p>
					</EvidenceExcerpt>
				),
			},
		],
	} satisfies ItemReviewData;
}
const threadReference = threadPage.work.item.reference;
const reply = threadPage.thread.messages[1];
if (!reply?.author) {
	throw new Error("The example needs a reply with a known author.");
}
const messageFinding = "Say who will update the saved route and when riders will see the change.";
const conversation = {
	...ownThread(threadPage).detail(2),
	status: "ready",
	reference: threadReference,
	asOf: threadPage.work.asOf,
	links: [],
	review: reviewWithFinding(
		{
			kind: "MESSAGE",
			source: threadReference,
			selected: 0,
			omissions: [],
			turns: [
				{
					author: reply.author,
					message: exampleReference({
						...threadReference.origin,
						kind: "chat.message",
						id: `${threadReference.id}/${reply.id}`,
					}),
					text: reply.text,
					sentAt: reply.sentAt,
				},
			],
		},
		messageFinding,
	),
} satisfies ReviewedItem;

const partLink = (anchor: string) => <a href={`#${anchor}`} />;
export const ThreadLink = meta.story({
	args: { state: withReview(conversation), partLink },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("link", { name: /Open in Slack/u }, { timeout: 5000 }),
		).toHaveAttribute("href", conversation.reference.url);
		await expect(
			await canvas.findByRole("link", { name: "View message" }, { timeout: 5000 }),
		).toHaveAttribute("href", `#message:${reply.id}`);
		await expect(
			canvas
				.getByRole("region", { name: "Thread messages" })
				.querySelector(`a[href="#message:${reply.id}"]`),
		).toBeVisible();
		await expect(canvas.getByText(/I would keep the stop/u)).toAppearBefore(
			canvas.getByText(messageFinding),
		);
		await expect(canvas.getAllByText(messageFinding)).toHaveLength(1);
	},
});
export const OneMessage = meta.story({
	args: { state: withReview(conversation, { partOnly: true }), part: `message:${reply.id}` },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/I would keep the stop/u)).toBeVisible();
		await expect(canvas.queryByText(/I drew the closed state/u)).toBeNull();
		await expect(await canvas.findByText(messageFinding)).toBeVisible();
		await expect(canvas.queryByText(/Partial thread/u)).toBeNull();
		await expect(
			within(canvas.getByRole("region", { name: "Thread messages" })).getByRole("link"),
		).toHaveAttribute("href", reply.url);
	},
});
const documentNative = ownDocument(documentPage).detail(2);
const quote = "The directions skip a closed stop.";
const passageFinding = "What should the rider do if this stop is the destination?";
const documentState = {
	...documentNative,
	status: "ready",
	reference: documentPage.work.item.reference,
	asOf: documentPage.work.asOf,
	revision: documentPage.work.revision,
	links: [],
	history: (
		<WorkHistory
			events={documentPage.document.history}
			historyDetails={documentNative.historyDetails}
			provider="OUTLINE"
		/>
	),
	review: reviewWithFinding(
		{
			kind: "PASSAGE",
			source: documentPage.work.item.reference,
			version: documentPage.work.revision,
			headings: ["What the directions do"],
			text: quote,
			quote,
			omissions: [],
		},
		passageFinding,
	),
} satisfies ReviewedItem;

export const Document = meta.story({
	args: { state: withReview(documentState), partLink },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("link", { name: "View passage" }, { timeout: 5000 }),
		).toHaveAttribute("href", "#passage:What the directions do");
		await expect(canvas.getByText(/The directions skip a closed stop/u)).toAppearBefore(
			canvas.getByText(passageFinding),
		);
		await expect(canvas.getAllByText(passageFinding)).toHaveLength(1);
		await expect(canvas.queryByText(/^As of /u)).toBeNull();
	},
});
export const OnePassage = meta.story({
	args: {
		state: withReview(documentState, { partOnly: true }),
		part: "passage:What the directions do",
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/The directions skip a closed stop/u)).toBeVisible();
		await expect(canvas.queryByText(/The stop stays on the map/u)).toBeNull();
		await expect(await canvas.findByText(passageFinding)).toBeVisible();
	},
});
export const RepeatedPassage = meta.story({
	args: {
		state: withReview(
			{
				...documentState,
				...ownDocument({
					...documentPage,
					document: {
						...documentPage.document,
						text: `# Other heading\n\n${quote}\n\n# What the directions do\n\n${quote}`,
					},
				}).detail(2),
			},
			{ partOnly: true },
		),
		part: "passage:What the directions do",
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(quote)).toBeVisible();
		await expect(canvas.queryByText(passageFinding)).toBeNull();
	},
});
const submission = "4481";
const selectedId = `${submission}/12:22`;
const boardFinding = "Who will check the reopening date with the operator?";
const boardState = {
	...ownBoard(boardPage).detail(2),
	status: "ready",
	reference: boardPage.work.item.reference,
	asOf: boardPage.work.asOf,
	revision: submission,
	links: [],
	review: reviewWithFinding(
		{
			kind: "SECTION",
			source: boardPage.work.item.reference,
			selectedId,
			version: submission,
			omissions: [],
			nodes: [
				{
					element: exampleReference({
						...boardPage.work.item.reference.origin,
						kind: "design.sticky",
						id: selectedId,
					}),
					text: "Show the reopening date under the name.",
				},
			],
		},
		boardFinding,
	),
} satisfies ReviewedItem;
export const Board = meta.story({
	args: { state: withReview(boardState), partLink },
	play: async ({ canvas }) => {
		const checks = within(
			await canvas.findByRole("list", { name: "Practice checks" }, { timeout: 5000 }),
		);
		await expect(await checks.findByRole("link", { name: "What we try next" })).toHaveAttribute(
			"href",
			"#sticky:12:22",
		);
		await expect(canvas.getByRole("link", { name: /Show the reopening date/u })).toHaveAttribute(
			"href",
			"#sticky:12:22",
		);
		await expect(canvas.getAllByText(boardFinding)).toHaveLength(1);
		await expect(checks.queryByText(boardFinding)).toBeNull();
		await expect(canvas.queryByText(/^As of /u)).toBeNull();
	},
});
export const OneSticky = meta.story({
	args: { state: withReview(boardState, { partOnly: true }), part: "sticky:12:22" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Show the reopening date under the name.")).toBeVisible();
		await expect(canvas.queryByText("Keep the stop. Mark it closed.")).toBeNull();
		await expect(await canvas.findByText(boardFinding)).toBeVisible();
	},
});

export const OtherSticky = meta.story({
	args: { state: withReview(boardState, { partOnly: true }), part: "sticky:12:21" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Keep the stop. Mark it closed.")).toBeVisible();
		await expect(canvas.queryByText(boardFinding)).toBeNull();
	},
});
export const StaffReview = meta.story({
	args: {
		state: withReview({
			...ready,
			review: {
				...ready.review,
				reviewedPerson: { id: "17", displayName: "Sam Rivera" },
				checks: undefined,
				link: <a href="#reviews" />,
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Review of Sam Rivera’s work/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Hephaestus review" })).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Practice checks" })).toBeNull();
		await expect(
			canvas.getByRole("list", { name: "Practice checks in this review" }),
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
		hidden: null,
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

	return {
		status: "ready",
		reference,
		work,
		asOf: minutesBefore(1),
		revision: changes.headSha === change.headSha ? undefined : changes.headSha,
		links: [],
		...nativeChange(change, 2),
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
			checks: [
				{
					checkId: "12",
					explanation: finding,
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
	} satisfies ReviewedItem;
}

const saveFinding =
	"Show what happens if saving fails. Can the rider try again without entering the stops a second time?";
const lineState = reviewedChange(
	{
		...pullDetail,
		discussions: {
			...pullDetail.discussions,
			threads: pullDetail.discussions.threads.map((entry) => ({ ...entry, resolved: false })),
		},
	},
	24,
	saveFinding,
);
const line = "file:src/route-editor/route.ts:NEW:24";
const atLine = {
	state: withReview(lineState, { partOnly: true }),
	frame: "panel" as const,
	part: line,
};
export const ReviewedLine = meta.story({
	args: atLine,
	play: async ({ canvas, canvasElement }) => {
		await expect(await canvas.findByText("Can we save an empty route?")).toBeVisible();
		await expect(canvasElement).toHaveTextContent("save(stops);");
		await expect(await canvas.findByText(saveFinding)).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const WithoutReview = meta.story({
	args: { ...atLine, state: withReview({ ...lineState, review: undefined }) },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Can we save an empty route?")).toBeVisible();
		await expect(canvas.queryByText(saveFinding)).toBeNull();
	},
});
export const OtherLine = meta.story({
	args: { ...atLine, part: "file:src/route-editor/route.ts:OLD:24" },
	play: async ({ canvas, canvasElement }) => {
		await canvas.findByText("Can we save an empty route?");
		await expect(canvasElement).toHaveTextContent("save(stops);");
		await expect(canvas.queryByText(saveFinding)).toBeNull();
	},
});
export const ReviewedPullRequest = meta.story({
	args: { state: withReview(reviewedChange(pullDetail, 24, saveFinding)) },
	play: async ({ canvas, userEvent }) => {
		const evidence = within(
			await canvas.findByRole("list", { name: "Practice checks" }, { timeout: 5000 }),
		);
		const jump = await evidence.findByRole("link", { name: /route.ts:24/u });
		await expect(evidence.queryByText(saveFinding)).toBeNull();
		await userEvent.click(canvas.getByRole("tab", { name: /^Files changed/u }));
		const files = canvas.getByRole("tabpanel", { name: /^Files changed/u });
		await expect(files).toHaveTextContent(/save\(stops\);.*Can we save an empty route/u);
		const note = within(files).getByText(saveFinding);
		const target = jump.getAttribute("href")?.slice(1) ?? "";
		await expect(jump.ownerDocument.getElementById(target)).toContainElement(note);
		await expect(canvas.queryByText(/^As of /u)).toBeNull();
	},
});

export const EarlierCommit = meta.story({
	args: { state: withReview(reviewedChange(pullDetail, 24, saveFinding, "1aa74c3")) },
	play: async ({ canvas, userEvent }) => {
		const evidence = within(
			await canvas.findByRole("list", { name: "Practice checks" }, { timeout: 5000 }),
		);
		await expect(
			await evidence.findByText("Selected new line", {}, { timeout: 5000 }),
		).toAppearBefore(evidence.getByText(saveFinding));
		await expect(
			evidence.getByRole("link", { name: /route.ts:24/u }).getAttribute("href"),
		).not.toMatch(/^#/u);
		await userEvent.click(canvas.getByRole("tab", { name: /^Files changed/u }));
		await expect(
			within(canvas.getByRole("tabpanel", { name: /^Files changed/u })).queryByText(saveFinding),
		).toBeNull();
	},
});

const reloadFinding =
	"What happens if the reload fails? Keep the last copy until the new one arrives.";

export const ReviewedMergeRequest = meta.story({
	args: {
		state: withReview(reviewedChange(detail, 17, reloadFinding)),
	},
	play: async ({ canvas, userEvent }) => {
		const evidence = within(
			await canvas.findByRole("list", { name: "Practice checks" }, { timeout: 5000 }),
		);
		await expect(await evidence.findByRole("link", { name: /load-route.ts:17/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Changes/u }));
		const files = canvas.getByRole("tabpanel", { name: /^Changes/u });
		await expect(within(files).getByText(reloadFinding)).toBeVisible();
		await expect(canvas.getAllByText(reloadFinding)).toHaveLength(1);
	},
});

export const LinkedFinding = meta.story({
	args: {
		state: withReview({ ...lineState, review: { ...lineState.review, link: undefined } }),
		partLink: (anchor) => <a href={`#${anchor}`} />,
	},
	play: async ({ canvas }) => {
		const checks = within(await canvas.findByRole("list", { name: "Practice checks" }));
		await expect(canvas.queryByRole("link", { name: "Open review" })).toBeNull();
		await expect(await checks.findByRole("link", { name: /route.ts:24/u })).toHaveAttribute(
			"href",
			`#${line}`,
		);
	},
});

export const Mention = meta.story({
	args: {
		state: withReview(lineState, { level: 3 }),
		at: { part: "DESCRIPTION", id: "description" },
		frame: "panel",
	},
	play: async ({ canvas, canvasElement }) => {
		const text = await canvas.findByRole("heading", { name: "How to check" });
		const marks = canvasElement.querySelectorAll("[data-arrival-highlight]");
		await expect(marks).toHaveLength(1);
		await expect(marks[0]?.parentElement).toContainElement(text);
	},
});
