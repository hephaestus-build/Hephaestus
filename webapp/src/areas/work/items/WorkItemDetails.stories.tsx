import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { EvidencePiece, GitHubDetail, GitLabDetail } from "@/api/types.gen";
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
import { EvidenceExcerpt } from "@/integrations/citations/EvidenceFrame";
import type { Artwork } from "@/integrations/define-integration";
import { adapter as figma } from "@/integrations/figma/artwork";
import { boardWork } from "@/integrations/figma/components/work-example";
import { adapter as github } from "@/integrations/github/artwork";
import { FilesChanged } from "@/integrations/github/components/WorkContent.stories";
import { adapter as gitlab } from "@/integrations/gitlab/artwork";
import { mergeRequestDetail as detail } from "@/integrations/gitlab/components/work-examples";
import { merge } from "@/integrations/items/token-examples";
import { adapter as outline } from "@/integrations/outline/artwork";
import { documentWork } from "@/integrations/outline/components/work-example";
import { adapter as slack } from "@/integrations/slack/artwork";
import { threadWork, threadPeople } from "@/integrations/slack/items/thread/work-example";
import { isAvailableReference } from "@/lib/item-reference";
import { withPageBehind, withStandardPage } from "@/stories/decorators";
import { issue, pull, thread } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow, expectNoPanelOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { storyWorld, selectItem } from "@/stories/world/world-api";
import { WorkItemDetails, type WorkItemState } from "./WorkItemDetails";

const asOf = minutesBefore(1);
const events = [
	{
		kind: "REVIEW_APPROVED",
		occurredAt: minutesBefore(11),
		actor: exampleReference({ ...merge.origin, kind: "person", id: "42", title: "Nia Vale" }),
		text: "I tried a reload with two waypoints. Both stayed on the map.",
	},
	{ kind: "PULL_REQUEST_OPENED", occurredAt: detail.work.createdAt ?? minutesBefore(47) },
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
			await canvas.findByRole("list", { name: "Practice results" }, { timeout: 5000 }),
		);
		const problem = findings.getByText("Test the reported problem").closest("li");
		await expect(problem).toHaveTextContent(/Not met.*Reload the page and check/u);
		await expect(canvas.queryByRole("list", { name: "Observations in this review" })).toBeNull();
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
			await expect(sidebar.getBoundingClientRect().left).toBeGreaterThan(
				reviewHeading.getBoundingClientRect().right,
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
						state={state.status === "ready" ? { ...state, ...nativeChange(detail, 3) } : state}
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
		await expect(canvas.queryByText("Hephaestus review")).toBeNull();
		await expectNoPageOverflow();
	},
});

function reviewWithFinding(piece: EvidencePiece, explanation: string) {
	return {
		recordedAt: minutesBefore(23),
		counts: { NOT_MET: 1 },
		link: <a href="#review" />,
		results: [
			{
				resultId: "13",
				practiceName: "Name the next step",
				outcome: "NOT_MET",
				evidence: (
					<EvidenceExcerpt state={{ status: "ready", piece }}>
						<p>{explanation}</p>
					</EvidenceExcerpt>
				),
			},
		],
	} satisfies NonNullable<Extract<WorkItemState, { status: "ready" }>["review"]>;
}
const { discussion } = threadWork;
const reply = discussion.messages[1];
const jonas = threadPeople[1];
if (!reply || !jonas || !reply.text) {
	throw new Error("The example needs a reply with a known author.");
}
const messageFinding = "Say who will update the saved route and when riders will see the change.";
const conversation = {
	...slack.workDetail(threadWork),
	status: "ready",
	reference: threadWork.item.reference,
	asOf: threadWork.asOf,
	links: [],
	discussion,
	discussionActors: threadPeople,
	review: reviewWithFinding(
		{
			kind: "MESSAGE",
			source: threadWork.item.reference,
			selected: 0,
			omissions: [],
			turns: [
				{
					author: jonas,
					message: exampleReference({
						...threadWork.item.reference.origin,
						kind: "chat.message",
						id: `${threadWork.item.reference.id}/${reply.ts}`,
					}),
					text: reply.text,
					sentAt: reply.sentAt,
				},
			],
		},
		messageFinding,
	),
} satisfies WorkItemState;

export const ThreadLink = meta.story({
	args: { state: conversation },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("link", { name: /Open in Slack/u }, { timeout: 5000 }),
		).toHaveAttribute("href", conversation.reference.url);
		await expect(
			await canvas.findByRole("link", { name: "View message" }, { timeout: 5000 }),
		).toBeVisible();
		await expect(canvas.getByText(/I would keep the stop/u)).toAppearBefore(
			canvas.getByText(messageFinding),
		);
		await expect(canvas.getAllByText(messageFinding)).toHaveLength(1);
	},
});
export const OneMessage = meta.story({
	args: { state: conversation, part: `message:${reply.ts}` },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/I would keep the stop/u)).toBeVisible();
		await expect(canvas.queryByText(/I drew the closed state/u)).toBeNull();
		await expect(canvas.queryByText(messageFinding)).toBeNull();
	},
});
const documentPage = outline.workDetail(documentWork, 2);
const quote = "The directions skip a closed stop.";
const passageFinding = "What should the rider do if this stop is the destination?";
const documentState = {
	...documentPage,
	status: "ready",
	reference: documentWork.item.reference,
	asOf: documentWork.asOf,
	revision: documentWork.revision,
	links: [],
	history: (
		<WorkHistory
			events={documentWork.history}
			historyDetails={documentPage?.historyDetails}
			provider="OUTLINE"
		/>
	),
	review: reviewWithFinding(
		{
			kind: "PASSAGE",
			source: documentWork.item.reference,
			version: documentWork.revision,
			headings: ["What the directions do"],
			text: quote,
			quote,
			omissions: [],
		},
		passageFinding,
	),
} satisfies WorkItemState;

export const Document = meta.story({
	args: { state: documentState },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("link", { name: "View passage" }, { timeout: 5000 }),
		).toBeVisible();
		await expect(canvas.getByText(/The directions skip a closed stop/u)).toAppearBefore(
			canvas.getByText(passageFinding),
		);
		await expect(canvas.getAllByText(passageFinding)).toHaveLength(1);
		await expect(canvas.queryByText(/^As of /u)).toBeNull();
	},
});
export const OnePassage = meta.story({
	args: { state: documentState, part: "passage:What the directions do" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/The directions skip a closed stop/u)).toBeVisible();
		await expect(canvas.queryByText(/The stop stays on the map/u)).toBeNull();
	},
});
const submission = "4481";
const selectedId = `${submission}/12:22`;
const boardFinding = "Who will check the reopening date with the operator?";
const boardState = {
	...figma.workDetail(boardWork),
	status: "ready",
	reference: boardWork.item.reference,
	asOf: boardWork.asOf,
	revision: submission,
	links: [],
	review: reviewWithFinding(
		{
			kind: "SECTION",
			source: boardWork.item.reference,
			selectedId,
			version: submission,
			omissions: [],
			nodes: [
				{
					element: exampleReference({
						...boardWork.item.reference.origin,
						kind: "design.sticky",
						id: selectedId,
					}),
					text: "Show the reopening date under the name.",
				},
			],
		},
		boardFinding,
	),
} satisfies WorkItemState;
export const Board = meta.story({
	args: { state: boardState },
	play: async ({ canvas }) => {
		const results = within(
			await canvas.findByRole("list", { name: "Practice results" }, { timeout: 5000 }),
		);
		await expect(await results.findByRole("link", { name: "What we try next" })).toBeVisible();
		await expect(canvas.getAllByText(boardFinding)).toHaveLength(1);
		await expect(results.queryByText(boardFinding)).toBeNull();
		await expect(canvas.queryByText(/^As of /u)).toBeNull();
	},
});
export const OneSticky = meta.story({
	args: { state: boardState, part: "sticky:12:22" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Show the reopening date under the name.")).toBeVisible();
		await expect(canvas.queryByText("Keep the stop. Mark it closed.")).toBeNull();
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
		await expect(canvas.getByText(/Review of Sam Rivera’s work/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Hephaestus review" })).toBeVisible();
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
			results: [
				{
					resultId: "12",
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
	} satisfies WorkItemState;
}

const saveFinding =
	"Show what happens if saving fails. Can the rider try again without entering the stops a second time?";
const pullDetail = FilesChanged.composed.args.detail;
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
const lineFinding = lineState.review.results[0];
if (!lineFinding) {
	throw new Error("The line needs a result.");
}
const atLine = {
	state: lineState,
	frame: "panel" as const,
	part: line,
	lineResult: { anchor: line, result: lineFinding, history: "First found in commit d8be241" },
	resultLink: (id: string) => <a href={`#practice-${id}`} />,
};
export const ReviewedLine = meta.story({
	args: atLine,
	play: async ({ canvas, canvasElement }) => {
		await expect(await canvas.findByText("Can we save an empty route?")).toBeVisible();
		await expect(canvasElement).toHaveTextContent("save(stops);");
		await expect(canvas.getByRole("link", { name: "Handle errors" })).toHaveAttribute(
			"href",
			"#practice-12",
		);
		await expect(canvas.getByText(saveFinding)).toBeVisible();
		await expect(canvas.getByText("First found in commit d8be241")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const WithoutReview = meta.story({
	args: { ...atLine, state: { ...lineState, review: undefined } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Can we save an empty route?")).toBeVisible();
		await expect(canvas.queryByText(saveFinding)).toBeNull();
		await expect(canvas.queryByText("First found in commit d8be241")).toBeNull();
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
	args: { state: reviewedChange(FilesChanged.composed.args.detail, 24, saveFinding) },
	play: async ({ canvas, userEvent }) => {
		const evidence = within(
			await canvas.findByRole("list", { name: "Practice results" }, { timeout: 5000 }),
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
	args: { state: reviewedChange(FilesChanged.composed.args.detail, 24, saveFinding, "1aa74c3") },
	play: async ({ canvas, userEvent }) => {
		const evidence = within(
			await canvas.findByRole("list", { name: "Practice results" }, { timeout: 5000 }),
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
		state: reviewedChange(detail, 17, reloadFinding),
	},
	play: async ({ canvas, userEvent }) => {
		const evidence = within(
			await canvas.findByRole("list", { name: "Practice results" }, { timeout: 5000 }),
		);
		await expect(await evidence.findByRole("link", { name: /load-route.ts:17/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Changes/u }));
		const files = canvas.getByRole("tabpanel", { name: /^Changes/u });
		await expect(within(files).getByText(reloadFinding)).toBeVisible();
		await expect(canvas.getAllByText(reloadFinding)).toHaveLength(1);
	},
});

const world = storyWorld();
function busyItem(id: string): WorkItemState {
	const { detail: response } = selectItem(world, id);
	if (!response) {
		throw new Error("The example needs an admitted item.");
	}
	const { item, history, relations, omitted, outcome } = response;
	const { reference } = item;
	const { provider } = reference.origin;
	const tools = new Map<string, Artwork>([
		["GITHUB", github],
		["GITLAB", gitlab],
		["SLACK", slack],
		["OUTLINE", outline],
		["FIGMA", figma],
	]);
	const native = tools.get(provider)?.workDetail?.(response, 2);
	return {
		...native,
		status: "ready",
		asOf: response.asOf,
		review: outcome
			? {
					...outcome,
					results: response.results,
				}
			: undefined,
		reference,
		discussion: response.discussion,
		discussionActors: history.flatMap(({ actor }) => (actor ? [actor] : [])),
		history: (
			<WorkHistory
				provider={provider}
				events={history}
				discussions={native?.discussions}
				historyDetails={native?.historyDetails}
				omitted={omitted}
			/>
		),
		links: relations.map(({ kind, item: other }) => ({
			label: kind === "CLOSES" ? "Closes" : "Closed by",
			reference: other.reference,
			link: <a href={`#${other.id}`} />,
		})),
	};
}
export const ReviewOnTheItem = meta.story({
	args: { state: busyItem(world.picks.mondayPullRequest) },
	play: async ({ canvas }) => {
		const results = within(await canvas.findByRole("list", { name: "Practice results" }));
		await expect(results.getByText(/No test sends the same reading twice/u)).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Open review" })).toBeNull();
	},
});

export const LargePullRequest = meta.story({
	args: { state: busyItem(world.picks.hugePullRequest) },
});
function activeMergeRequest() {
	const [change] = world.items
		.filter((item) => item.readable && item.tool === "GITLAB" && item.kind === "scm.pull_request")
		.sort((a, b) => b.commentCount - a.commentCount);
	if (!change) {
		throw new Error("The example needs a readable merge request.");
	}
	return busyItem(change.id);
}
export const LargeMergeRequest = meta.story({ args: { state: activeMergeRequest() } });
export const IncidentThread = meta.story({ args: { state: busyItem(world.picks.incidentThread) } });
export const LongDocument = meta.story({ args: { state: busyItem(world.picks.releaseChecklist) } });
export const Retrospective = meta.story({ args: { state: busyItem(world.picks.retroBoard) } });
export const LongTitle = meta.story({
	args: { state: busyItem(world.picks.longestTitle) },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("heading", { level: 1 }, { timeout: 5000 })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const LinkedFinding = meta.story({
	args: { state: lineState, partLink: (anchor) => <a href={`#${anchor}`} /> },
	play: async ({ canvas }) => {
		const results = within(await canvas.findByRole("list", { name: "Practice results" }));
		await expect(await results.findByRole("link", { name: /route.ts:24/u })).toHaveAttribute(
			"href",
			`#${line}`,
		);
	},
});

const mention = selectItem(world, world.picks.mondayPullRequest).links.find(
	({ there }) => there?.part === "COMMENT",
)?.there;
if (!mention) {
	throw new Error("The pull request needs a comment on the issue.");
}
export const Mention = meta.story({
	args: { state: busyItem(world.picks.mondayIssue), at: mention, frame: "panel" },
	play: async ({ canvas, canvasElement }) => {
		const text = await canvas.findByText(mention.text);
		const marks = canvasElement.querySelectorAll("[data-arrival-highlight]");
		await expect(marks).toHaveLength(1);
		await expect(marks[0]?.parentElement).toContainElement(text);
	},
});
