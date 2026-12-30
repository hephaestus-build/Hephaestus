import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";

import type { ActivityWork } from "@/api/types.gen";
import { articleRef } from "@/integrations/items/token-examples";
import {
	ada,
	GITLAB_WORK_LOG,
	LONG_WORK_LOG,
	WORK_LOG,
	WORKSPACE_WORK_LOG,
	gitLabMergeRequest,
	gitLabUser,
	chen,
	hephaestusRepo,
} from "@/stories/activity-story-data";
import { atlasReaderId, atlasWeek } from "@/stories/atlas-activity";
import { withStandardPage } from "@/stories/decorators";
import { board, thread, notes } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectListPlaceholders } from "@/stories/loading-more";
import { expectNoPageOverflow } from "@/stories/reflow";
import type { SourceActivity } from "./SourceActivityRow";

import { ActivityWorkLog, type ActivityWorkLogState } from "./ActivityWorkLog";
import type { CopyWorkActionProps } from "./CopyWorkAction";

const onLoadMore = fn();
const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ActivityWorkLog,
	decorators: [
		withStandardPage,
		(Story) => (
			<WorkWorkspace value="atlas">
				<Story />
			</WorkWorkspace>
		),
	],
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
		subject: { people: "one", userId: ada.id },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const [today] = canvas.getAllByRole("list");
		await expect(today).toHaveAccessibleName("Today");
		// Two reviews and forty comments on Chen's pull request are one row.
		const request = await canvas.findByText("hephaestus-build/Hephaestus#2287");
		const row = request.closest("li");
		if (!row) {
			throw new Error("Missing pull request row");
		}
		await expect(within(row).getByRole("img", { name: "40 comments on code" })).toBeVisible();
		await expect(
			canvas.getByText("Changes requested", { selector: "[aria-hidden=true]" }),
		).toBeVisible();
		// The work the provider no longer has keeps its row, named and drawn by what it was.
		await expect(canvas.getByText("A piece of work that is no longer available")).toBeVisible();

		await expect(canvas.getByRole("img", { name: "Commented" })).toBeVisible();
		await expect(within(row).getByText("chen")).toBeVisible();
		await expect(canvas.getAllByText("ada")).toHaveLength(3);
	},
});

/** Several people's timeline: each row shows who did it. */
export const Workspace = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORKSPACE_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
		subject: { people: "several" },
	},
	play: async ({ canvas }) => {
		const people = canvas.getByRole("button", { name: /Ada Lovelace.*Fay Iyer/u });
		await expect(people).toHaveTextContent("+2");
	},
});

export const LongTitles = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: LONG_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "1,000 comments on code" })).toBeVisible();
	},
});

export const MoreToLoad = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: true,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		// The end of the log is in view, so the next page loads with no press; the press stays.
		await waitFor(async () => expect(onLoadMore).toHaveBeenCalled());
		await expect(canvas.getByRole("button", { name: "Show earlier activity" })).toBeVisible();
	},
});

/** While another range loads, the previous range's rows stay, dimmed and marked busy. */
export const Stale = meta.story({
	args: {
		state: {
			status: "ready",
			stale: true,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		const [today] = canvas.getAllByRole("list");
		await expect(today?.closest("[aria-busy]")).toHaveAttribute("aria-busy", "true");
	},
});

/** An earlier day of placeholder rows follows the last day, inside the busy log. */
export const LoadingMore = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: true,
			isLoadingMore: true,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const placeholder = canvasElement.querySelector("[data-loading-row]");
		const log = placeholder?.parentElement;
		await expect(log).not.toBeUndefined();
		if (log == null) {
			return;
		}
		// The day's label, then three rows of state icon, title, reference and time.
		await expectListPlaceholders(log, { rows: 1, bars: 1 + 3 * 4 });
		// After the last day, before the end of the list.
		await expect(placeholder?.nextElementSibling).toHaveAttribute("data-list-end");
	},
});

export const LoadMoreFailed = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: true,
			isLoadingMore: false,
			loadMoreError: new Error("Network down"),
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load earlier activity");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** A refresh failed: the work already read stays, under a warning that it may be out of date. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not refresh activity");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		const [today] = canvas.getAllByRole("list");
		await expect(today).toHaveAccessibleName("Today");
	},
});

export const RefreshRetrying = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in this period")).toBeVisible();
	},
});

/** The first sync may still run, so the empty list does not read as no work. */
export const EmptyWhileSyncing = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
			syncing: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in this period")).toBeVisible();
		await expect(canvas.getByText(/A sync is still running/u)).toBeVisible();
	},
});

export const GitLab = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: GITLAB_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("A piece of work that is no longer available")).toBeVisible();
		for (const [number, title] of [
			["2294", /Show the review decision beside the reviewers/u],
			["2287", /Group the timeline by the work it happened on/u],
		] as const) {
			const address = await canvas.findByText(`aet/pipelines!${number}`);
			const row = address.closest("li");
			if (!row) {
				throw new Error("Missing merge request row");
			}
			await expect(within(row).getByRole("img", { name: "Merge request · Merged" })).toBeVisible();
			await expect(within(row).getByRole("link", { name: title })).toHaveAttribute(
				"href",
				`https://gitlab.example.com/aet/pipelines/-/merge_requests/${number}`,
			);
		}
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	args: {
		state: {
			status: "ready",
			stale: false,
			items: LONG_WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore,
			copy,
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

const issues: ActivityWork[] = [
	"Restore a backup on a clean host",
	"Keep failed backups for seven days",
	"Check the archive before upload",
	"Notify the team when a backup fails",
	"Document how to rotate backup keys",
	"Verify the database after a restore",
].map((title, index) => {
	const id = index + 201;
	const lastOccurredAt = new Date(2026, 8, 24, 15, 50 - index);
	return {
		id: `work:${id}`,
		hasLinkedWork: false,
		occurrences: [{ kind: "ISSUE_OPENED", occurredAt: lastOccurredAt, actorId: ada.id }],
		lastOccurredAt,
		people: [ada],
		actions: [{ kind: "ISSUE_OPENED", count: 1 }],
		work: {
			id,
			author: ada,
			type: "ISSUE",
			state: "OPEN",
			isDraft: false,
			createdAt: lastOccurredAt,
			updatedAt: lastOccurredAt,
			repository: hephaestusRepo,
			reference: exampleReference({
				provider: "GITHUB",
				kind: "scm.issue",
				id: String(id),
				title,
				nativeLabel: `#${id}`,
				state: { code: "OPEN", name: "Open" },
				place: hephaestusRepo.reference,
				url: `https://github.com/hephaestus-build/Hephaestus/issues/${id}`,
			}),
		},
	};
});
const approvedAt = new Date(2026, 8, 24, 14);
const approval: ActivityWork = {
	id: "work:300",
	hasLinkedWork: false,
	itemId: "8300",
	occurrences: [{ kind: "REVIEW_APPROVED", occurredAt: approvedAt, actorId: chen.id }],
	work: { ...gitLabMergeRequest, createdAt: new Date(2026, 8, 23, 11), updatedAt: approvedAt },
	people: [gitLabUser(chen)],
	lastOccurredAt: approvedAt,
	actions: [{ kind: "REVIEW_APPROVED", count: 1 }],
};
const memberState = {
	status: "ready",
	stale: false,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore,
	workspaceSlug: "atlas",
	period: { kind: "custom", from: new Date(2026, 8, 21), to: new Date(2026, 8, 27) },
	items: [...issues, approval],
} satisfies ActivityWorkLogState;

/** A member sees both places. The smaller project stays visible when the repository has more than five items. */
export const ByPlace = meta.story({
	args: { state: memberState, subject: { people: "several" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByText("Mon")).toHaveLength(1);
		await expect(canvas.getByText("Latest event")).toBeVisible();
		await expect(canvas.queryByText("Week of")).toBeNull();
		const repository = canvas.getByRole("list", { name: /hephaestus-build\/Hephaestus/u });
		const project = canvas.getByRole("list", { name: /aet\/pipelines/u });
		const name = canvas.getByText("hephaestus-build/Hephaestus");
		await expect(name.getBoundingClientRect().height).toBeLessThan(
			3 * Number.parseFloat(getComputedStyle(name).lineHeight),
		);
		await expect(canvas.getByText("6 issues")).toBeVisible();
		await expect(
			within(project)
				.getByRole("button", { name: /Events for/u })
				.closest("[data-agent-hidden]"),
		).not.toBeNull();
		await expect(canvas.getByText("1 merge request")).toBeVisible();
		await expect(within(repository).getAllByRole("listitem")).toHaveLength(5);
		await expect(await within(project).findByText("!42")).toBeVisible();
		await expect(
			within(project).getByRole("link", { name: "Split the pipeline into build and test stages" }),
		).toHaveAttribute("href", "/w/atlas/work/items/8300");
		await userEvent.click(canvas.getByRole("button", { name: "Show all 6" }));
		await expect(
			within(repository).getByRole("link", { name: /Verify the database/u }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show fewer" }));
		await expect(
			within(repository).queryByRole("link", { name: /Verify the database/u }),
		).toBeNull();
	},
});

/** This reader has access only to the project. Its counts and item list come from that response alone. */
export const RestrictedMember = meta.story({
	args: { state: { ...memberState, items: [approval] }, subject: { people: "several" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText(/hephaestus-build|issues|restore/iu)).toBeNull();
		await expect(canvas.queryByRole("link", { name: /Linked work/u })).toBeNull();
		await expect(canvas.queryByText(/Your review ·/u)).toBeNull();
		await expect(
			canvas.getByRole("button", { name: /Events for.*Approved.*Chen Wei/u }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Events for/u }));
		await expect(canvas.queryByRole("link", { name: /Chen Wei/u })).toBeNull();
		await expect(canvas.getAllByText(/Chen Wei/u)[0]).toBeVisible();
		await expect(canvas.getByText("1 merge request")).toBeVisible();
	},
});

/** A page can lose its final visible row while an earlier page is still available. */
export const EmptyPageWithCursor = meta.story({
	args: {
		state: { ...memberState, items: [], hasMore: true, onLoadMore: fn() },
		subject: { people: "several" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No activity in this period")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Show earlier activity" })).toBeEnabled();
	},
});

/** Until the final page loads, every place count describes only the loaded items. */
export const PartialPlaces = meta.story({
	args: {
		state: { ...memberState, hasMore: true, onLoadMore: fn() },
		subject: { people: "several" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("6 issues loaded")).toBeVisible();
		await expect(canvas.getByText("1 merge request loaded")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Show earlier activity" })).toBeEnabled();
	},
});

const reviewed = {
	...approval,
	hasLinkedWork: true,
	outcome: {
		reviewId: "2204bb23-7e06-415d-bc55-09fdef3beff0",
		aboutYou: [],
		resultIds: [
			"9114548c-5874-458a-afaf-86429f0ab101",
			"9114548c-5874-458a-afaf-86429f0ab102",
			"9114548c-5874-458a-afaf-86429f0ab103",
		],
		recordedAt: new Date(2026, 8, 24, 17),
		counts: { MET: 2, NOT_MET: 1 },
	},
} satisfies ActivityWork;

/** This reader owns the merge request. The authorized review moves the project ahead of the repository. */
export const Author = meta.story({
	args: { state: { ...memberState, items: [...issues, reviewed] }, subject: { people: "several" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByRole("list")[0]).toHaveAccessibleName(/aet\/pipelines/u);
		const link = canvas.getByRole("link", { name: /Linked work for.*!42/u });
		await expect(link).toHaveAttribute("href", expect.stringContaining("8300"));
		await userEvent.click(canvas.getByRole("button", { name: /Events for.*!42.*Your review/u }));
		const own = await canvas.findByRole("link", { name: "Your review · 2 met, 1 not met" });
		await expect(own).toHaveAttribute(
			"href",
			expect.stringMatching(/\/w\/atlas\/reviews\/2204bb23-7e06-415d-bc55-09fdef3beff0/u),
		);
	},
});

/** This administrator can see the linked work. The response has no personal review. */
export const Administrator = meta.story({
	args: {
		state: { ...memberState, items: [...issues, { ...approval, hasLinkedWork: true }] },
		subject: { people: "several" },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByRole("list")[0]).toHaveAccessibleName(/hephaestus-build/u);
		await expect(canvas.getByRole("link", { name: /Linked work for.*!42/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Events for.*!42.*Approved/u }));
		await expect(canvas.queryByRole("link", { name: /Your review/u })).toBeNull();
		await expect(canvas.queryByRole("img", { name: "Hephaestus" })).toBeNull();
	},
});

export const Refused = meta.story({
	args: { state: { status: "error", error: { status: 403 }, onRetry: fn(), pending: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
		await expect(canvas.queryByText(/Your review|pipelines|issues/u)).toBeNull();
	},
});

/** A later review outside this period must not affect the order or leave a mark on the axis. */
export const ReviewOutsidePeriod = meta.story({
	args: {
		state: {
			...memberState,
			items: [
				...issues,
				{ ...reviewed, outcome: { ...reviewed.outcome, recordedAt: new Date(2026, 8, 28) } },
			],
		},
		subject: { people: "several" },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByRole("list")[0]).toHaveAccessibleName(/hephaestus-build/u);
		await userEvent.click(canvas.getByRole("button", { name: /Events for.*!42.*Approved/u }));
		await expect(canvas.queryByRole("link", { name: /Your review/u })).toBeNull();
		await expect(canvas.queryByText(/Your review ·/u)).toBeNull();
	},
});

/** A visible merge request can still have events when the provider supplies no place. */
export const Unplaced = meta.story({
	args: {
		state: {
			...memberState,
			items: [
				{
					...approval,
					work: {
						...gitLabMergeRequest,
						repository: undefined,
						createdAt: new Date(2026, 8, 23, 11),
						updatedAt: approvedAt,
						reference: exampleReference({
							provider: "GITLAB",
							host: "gitlab.example.com",
							kind: "scm.pull_request",
							id: "300",
							nativeLabel: "!42",
							title: "Split the pipeline into build and test stages",
							state: { code: "OPEN", name: "Open" },
						}),
					},
				},
			],
		},
		subject: { people: "one", userId: chen.id },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Other activity")).toBeVisible();
		const expand = canvas.getByRole("button", { name: /Events for.*!42.*Approved.*Chen Wei/u });
		await userEvent.click(expand);
		await expect(expand).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.queryByText("Period totals")).toBeNull();
		await expect(canvas.queryByText(/aet\/pipelines/u)).toBeNull();
	},
});

const channel = exampleReference({
	provider: thread.origin.provider,
	sourceKey: thread.origin.sourceKey,
	kind: "chat.channel",
	id: "51",
	title: "maps",
});
const collection = exampleReference({
	provider: notes.origin.provider,
	sourceKey: notes.origin.sourceKey,
	kind: "docs.collection",
	id: "52",
	title: "Field notes",
});
function eventItem(
	reference: SourceActivity["reference"],
	kind: string,
	day: number,
	hour: number,
): SourceActivity {
	const occurredAt = new Date(2026, 8, day, hour);
	const actor = exampleReference({
		provider: reference.origin.provider,
		sourceKey: reference.origin.sourceKey,
		kind: "person",
		id: "31",
		title: "Ari Rowan",
	});
	return {
		reference,
		itemId: reference.id,
		lastOccurredAt: occurredAt,
		hasLinkedWork: false,
		omitted: 0,
		occurrences: [{ kind, occurredAt, actor }],
		actions: [{ kind, count: 1 }],
	};
}
const replies = eventItem({ ...thread, place: channel }, "REPLIED", 26, 18);
const sourceItems = [
	eventItem({ ...notes, place: collection }, "PUBLISHED", 22, 13),
	{
		...replies,
		actions: [
			{ kind: "CREATED", count: 1 },
			{ kind: "REPLIED", count: 5 },
		],
		omitted: 3,
		occurrences: [
			...replies.occurrences,
			{ kind: "REPLIED", occurredAt: new Date(2026, 8, 25, 11) },
			{ kind: "REPLIED", occurredAt: new Date(2026, 8, 23, 11) },
		],
	},
	eventItem(
		{ ...board, noun: { one: "FigJam board", many: "FigJam boards" } },
		"SUBMITTED",
		24,
		15,
	),
];

export const ConnectedWork = meta.story({
	args: { state: { ...memberState, sourceItems }, subject: { people: "several" } },
	play: async ({ canvas, userEvent }) => {
		const groups = canvas.getAllByRole("list");
		await expect(groups).toHaveLength(5);
		await expect(groups[0]).toHaveAccessibleName(/#maps/u);
		await expect(groups[1]).toHaveAccessibleName(/hephaestus-build/u);
		await expect(groups[2]).toHaveAccessibleName(/Figma/u);
		await expect(groups[3]).toHaveAccessibleName(/aet\/pipelines/u);
		await expect(groups[4]).toHaveAccessibleName(/Field notes/u);
		// GitHub's own row names the author by login; the event beside it names the person.
		await expect(await canvas.findAllByText("ada")).toHaveLength(5);
		await expect(canvas.getAllByRole("button", { name: /Opened.*Ada Lovelace/u })).toHaveLength(5);
		await expect(canvas.getByText("Bob Brenner")).toBeVisible();
		await expect(canvas.getByText("Chen Wei")).toBeVisible();
		await expect(canvas.getByText("Latest 3 of 6 events")).toBeVisible();
		const threadEvents = await within(canvas.getByRole("list", { name: /#maps/u })).findByRole(
			"button",
			{ name: /Where did the stops go.*Replied/u },
			{ timeout: 5000 },
		);
		await expect(threadEvents).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Show all 6" })).toBeVisible();
		await userEvent.click(threadEvents);
		await expect(await canvas.findByText("5 replies")).toBeVisible();
		await expect(canvas.getByText("1 first message")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A second document tool shares the title, path and local identifier, but not the destination. */
export const SameDocumentName = meta.story({
	args: {
		state: {
			...memberState,
			items: [],
			sourceItems: [
				{ ...eventItem(articleRef, "PEER_EDIT", 26, 12), itemId: "208" },
				{
					...eventItem(
						{ ...notes, title: articleRef.title, path: articleRef.path, id: articleRef.id },
						"PUBLISHED",
						26,
						11,
					),
					itemId: "209",
				},
			],
		},
		subject: { people: "several" },
	},
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("list", { name: /Quillroom/u });
		await expect(group).not.toHaveAccessibleName(/seminar.example.org/u);
		const paper = within(group);
		const document = within(canvas.getByRole("list", { name: /Outline/u }));
		await expect(paper.getByRole("link", { name: /Whose names/u })).toHaveAttribute(
			"href",
			"/w/atlas/work/items/208",
		);
		await expect(document.getByRole("link", { name: /Whose names/u })).toHaveAttribute(
			"href",
			"/w/atlas/work/items/209",
		);
		await expect(paper.getByText(/Open to edits/u)).toBeVisible();
		await userEvent.click(paper.getByRole("button", { name: /Events for/u }));
		await expect(paper.getByRole("link", { name: /Item details for/u })).toHaveAttribute(
			"href",
			expect.stringContaining("208"),
		);
		await userEvent.click(document.getByRole("button", { name: /Events for/u }));
		await expect(document.getByRole("link", { name: /Item details for/u })).toHaveAttribute(
			"href",
			expect.stringContaining("209"),
		);
		await expectNoPageOverflow();
	},
});

export const NoCodeAccount = meta.story({
	args: { state: { ...memberState, items: [], sourceItems }, subject: { people: "one" } },
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("button", { name: /Journey maps.*Submitted/u }),
		).toBeVisible();
		await expect(
			await canvas.findByRole("button", { name: /Crossing the river.*Published/u }),
		).toBeVisible();
		await expect(canvas.queryByText("No activity in this period")).toBeNull();
		await expectNoPageOverflow();
	},
});

/**
 * Maya sees the team's work for 7–13 December 2026 and her review on GitHub #219.
 * This fictional week includes a FigJam board submission and two Outline document events.
 * The log has no individual board edits, Outline comments, check runs, commits or line counts.
 */
export const AtlasWeek = meta.story({
	args: {
		state: { ...memberState, ...atlasWeek },
		subject: { people: "one", userId: atlasReaderId },
	},
	play: async ({ canvas, userEvent }) => {
		const groups = canvas.getAllByRole("list");
		await expect(groups).toHaveLength(5);
		const project = within(canvas.getByRole("list", { name: /atlas\/routing/u }));
		await expect(project.getByText("Maya Chen")).toBeVisible();
		await expect(project.queryByText("maya")).toBeNull();
		await expect(project.getAllByRole("img", { name: "Merge request · Merged" })).toHaveLength(2);
		await expect(groups[0]).toHaveAccessibleName(/atlas\/routing/u);
		const label = canvas.getByText("atlas/routing");
		await expect(getComputedStyle(label).fontSize).toBe(
			getComputedStyle(canvas.getByText("GitLab")).fontSize,
		);
		await expect(groups[1]).toHaveAccessibleName(/atlas\/maps/u);
		await expect(groups[2]).toHaveAccessibleName(/#field-tests/u);
		await expect(groups[3]).toHaveAccessibleName(/Field manual/u);
		await expect(groups[4]).toHaveAccessibleName(/Figma/u);
		await expect(
			await canvas.findByRole("button", { name: /Trail planning.*Submitted/u }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Events for.*#219.*Your review/u }));
		await expect(
			await canvas.findByRole("link", { name: "Your review · 2 met, 1 not met" }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
