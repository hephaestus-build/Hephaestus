import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import type { VisibleReference } from "@/api/types.gen";
import { apiPull, openPull, sam } from "@/integrations/items/token-examples";
import { board, issue, merge, notes, thread } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore, daysBefore } from "@/stories/story-clock";
import type { WorkItemPage } from "./work-reads";
import { WorkList } from "./WorkList";

function ready(rows: VisibleReference[], total?: number, nextCursor?: string) {
	const page: WorkItemPage = {
		content: rows.map((reference, index) => ({
			id: reference.itemId ?? reference.id,
			reference: { ...reference, itemId: reference.itemId ?? reference.id },
			kind: reference.kind,
			tool: reference.origin.provider,
			lastEventAt: index < 2 ? minutesBefore(8 + index * 12) : daysBefore(index - 1),
			people: [],
			labels: [],
		})),
		nextCursor,
	};
	return {
		status: "ready",
		page,
		total:
			total === undefined
				? undefined
				: { count: total, query: `kind=${rows[0]?.kind ?? "scm.pull_request"}` },
	} as const;
}
const mixed = ready([openPull, thread, { ...merge, itemId: "merge-18" }, notes, issue, board]);
const pullFilter = { tool: openPull.origin.provider, kind: openPull.kind };
const requests = ready([openPull, apiPull], 2);
const author = { key: "member.17", name: "Sam", account: { ...sam, origin: openPull.origin } };
const reviewer = {
	key: "member.18",
	name: "Lee Park",
	account: { ...author.account, id: "lee", title: "Lee Park" },
};
const sectionRequests = ready(
	[
		"Restore the last stop after sign-in",
		"Announce platform changes to screen readers",
		"Keep route colours visible in dark mode",
		"Show the next departure at midnight",
		"Cache the timetable for offline use",
		"Mark closed stations on the route",
	].map((title, index) => ({
		...openPull,
		id: `pull-${index}`,
		nativeLabel: `#${80 + index}`,
		title,
	})),
	12,
	"next",
);
for (const { page } of [requests, sectionRequests]) {
	for (const [index, item] of page.content.entries()) {
		item.people = [
			{ role: "author", person: index === 0 ? author : reviewer },
			{ role: "reviewer", person: index === 0 ? reviewer : author },
		];
	}
}
const onMore = fn();
const onRetry = fn();
const meta = preview.meta({
	component: WorkList,
	args: {
		state: ready([openPull, apiPull], 2),
		itemLink: (id) => <a href={`#work-${id}`} />,
		placeLink: (key) => <a href={`#place-${key}`} />,
		personLink: (key) => <a href={`#person-${key}`} />,
	},
});
export const Normal = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("2 results");
		await expect(await canvas.findByRole("link", { name: /Save the last stop/u })).toHaveAttribute(
			"href",
			"#work-change-18",
		);
	},
});
export const Mixed = meta.story({
	args: { state: mixed },
	play: async ({ canvas }) => {
		// The tool's own row replaces the plain one when it loads, so each attempt queries again.
		await waitFor(async () =>
			expect(canvas.getByRole("link", { name: /Where did the stops go/u })).toBeVisible(),
		);
		await expect(canvas.queryByRole("status")).toBeNull();
		await expect(canvas.getAllByRole("time").map((time) => time.getAttribute("datetime"))).toEqual(
			mixed.page.content.map((item) => item.lastEventAt?.toISOString()),
		);
		// Every row tells its time in one way: how long ago, with the exact time behind it.
		await expect(canvas.getAllByText(/^\d+ (?:minutes|days?) ago$/u)).toHaveLength(6);
		await canvas.findByRole("img", { name: /Merge request/u });
		await waitFor(async () => {
			const titles = canvas
				.getAllByRole("link")
				.filter((link) => link.getAttribute("href")?.startsWith("#work-") === true);
			await expect(titles).toHaveLength(mixed.page.content.length);
			await expect(new Set(titles.map((title) => title.getBoundingClientRect().left)).size).toBe(1);
		});
		await expectNoPageOverflow();
	},
});
/** A list in another order than time: a row has no time of the list. */
export const WithoutTime = meta.story({
	args: { state: mixed, hideTime: true },
	play: async ({ canvas }) => {
		// The tool's own row replaces the plain one when it loads, so each attempt queries again.
		await waitFor(async () =>
			expect(canvas.getByRole("link", { name: /Where did the stops go/u })).toBeVisible(),
		);
		await expect(canvas.queryByText("Last change")).toBeNull();
	},
});
export const PullRequests = meta.story({
	args: { state: requests, typeFilter: pullFilter },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Pull request" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Reviewers" })).toBeVisible();
		await expect(await canvas.findByRole("link", { name: /Save the last stop/u })).toHaveAttribute(
			"href",
			"#work-change-18",
		);
	},
});
export const Section = meta.story({
	args: {
		typeFilter: pullFilter,
		section: {
			showAllLink: <a href="#pull-requests" />,
			limit: 5,
			waiting: <a href="#review">Waiting for review · 2</a>,
		},
		itemLink: (id, type, ids) => <a href={`#${id}`} data-type={type} data-order={ids.join(",")} />,
		state: sectionRequests,
		onMore,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Pull requests" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Show all pull requests" })).toHaveAttribute(
			"href",
			"#pull-requests",
		);
		await expect(canvas.getAllByRole("row")).toHaveLength(6);
		await expect(canvas.getByRole("link", { name: /Waiting for review/u })).toHaveAttribute(
			"href",
			"#review",
		);
		const row = await canvas.findByRole("link", { name: /Restore the last stop/u });
		await expect(row).toHaveAttribute("data-order", "pull-0,pull-1,pull-2,pull-3,pull-4");
		// The row gives its link the type of the work, as the tool names it.
		await expect(row).toHaveAttribute("data-type", "github.pull_request");
		await expect(canvas.queryByRole("button", { name: "Show more work" })).toBeNull();
	},
});
export const Empty = meta.story({
	args: { state: ready([], 0) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No work in this period")).toBeVisible();
	},
});
/** The query names a status, not days, so the empty list names no period. */
export const EmptyWithoutPeriod = meta.story({
	args: { state: ready([], 0), current: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No work here")).toBeVisible();
	},
});
/** While a tool imports, an empty list is no claim that there is no work. */
export const StillImporting = meta.story({
	args: { state: ready([], 0), importing: ["GitHub"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No work yet")).toBeVisible();
		await expect(
			canvas.getByText("GitHub is still importing, so work can be missing."),
		).toBeVisible();
	},
});
/** The list has work already. The line over it says that more can come. */
export const StillImportingWithWork = meta.story({
	args: { importing: ["GitHub"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("GitHub is still importing, so work can be missing."),
		).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent("2 results");
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("Unavailable"), pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
export const ManyRows = meta.story({
	args: {
		state: ready(
			Array.from({ length: 20 }, (_, i) => ({
				...openPull,
				id: `row-${i}`,
				nativeLabel: `#${80 + i}`,
				title: `Restore the saved route for station ${i + 1}`,
			})),
			37,
			"next",
		),
		onMore,
	},
});
export const LongNames = meta.story({
	args: {
		state: ready(
			[
				{
					...openPull,
					title:
						"Keep the map at the last stop when the connection drops between two stations and the passenger reopens the route",
				},
			],
			1,
		),
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	args: { state: mixed },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const PullRequestsPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	args: { state: requests, typeFilter: pullFilter },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await expectNoPageOverflow();
	},
});
export const MergeRequests = meta.story({ args: { state: ready([merge], 1) } });
export const Issues = meta.story({ args: { state: ready([issue], 1) } });
export const Threads = meta.story({
	args: {
		state: ready([thread], undefined, "older"),
		typeFilter: { tool: thread.origin.provider, kind: thread.kind },
		onMore,
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("status")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show more work" }));
		await expect(onMore).toHaveBeenCalledWith("older");
	},
});
export const Documents = meta.story({ args: { state: ready([notes]) } });
export const Boards = meta.story({ args: { state: ready([board]) } });
export const LoadingMore = meta.story({
	args: { state: ready([thread], undefined, "older"), onMore, loadingMore: true },
});

const yours = ready([openPull, thread, notes]);
for (const item of yours.page.content) {
	if (item.reference.id === openPull.id) {
		item.reason = "requests";
	}
}
export const Yours = meta.story({
	args: { state: yours },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Review requested")).toBeVisible();
	},
});
