import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { VisibleReference } from "@/api/types.gen";
import { apiPull, openPull, related } from "@/integrations/items/token-examples";
import { board, issue, merge, notes, thread } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import type { WorkItemPage } from "./work-reads";
import { WorkList } from "./WorkList";

function ready(rows: VisibleReference[], total?: number, nextCursor?: string) {
	const page: WorkItemPage = {
		asOf: minutesBefore(1),
		content: rows.map((reference) => ({
			id: reference.id,
			reference: { ...reference, itemId: reference.id },
			kind: reference.kind,
			tool: reference.origin.provider.toLowerCase(),
			people: [],
			labels: [],
		})),
		total:
			total === undefined
				? undefined
				: { count: total, query: `kind=${rows[0]?.kind ?? "scm.pull_request"}` },
		nextCursor,
	};
	return { status: "ready", page } as const;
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
export const Empty = meta.story({ args: { state: ready([], 0) } });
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
	args: { state: ready(related, related.length) },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const MergeRequests = meta.story({ args: { state: ready([merge], 1) } });
export const Issues = meta.story({ args: { state: ready([issue], 1) } });
export const Threads = meta.story({
	args: { state: ready([thread], undefined, "older"), onMore },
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
