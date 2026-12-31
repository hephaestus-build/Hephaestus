import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { LazyPart } from "@/components/patterns/status/LazyPart";
import { lazyComponent } from "@/lib/lazy-component";
import { PEOPLE, peopleOf, readyPeople, WORK_LOG } from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";

import { LazyPeopleList, LazyWorkLog } from "./LazyActivityLists";
import { MemberSectionsLoading } from "./MemberSectionsLoading";
import { NeedsYouLoading, OpenWorkLoading } from "./OpenWorkLoading";
import { PeopleListLoading } from "./PeopleListLoading";
import { WorkLogLoading } from "./WorkLogLoading";
import { workspacePeopleState } from "./workspace-people";

/** A list whose code is gone, as after a deploy removed the file that an open tab asks for. */
const gone = lazyComponent<object>(async () => {
	throw new TypeError("Failed to fetch dynamically imported module: /assets/ActivityWorkLog.js");
});

const meta = preview.meta({
	component: LazyWorkLog,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		state: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
		},
		subject: { people: "several" },
	},
});

/** The work log loads its code when it opens. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const lists = await canvas.findAllByRole("list", undefined, { timeout: 5000 });
		await expect(lists.length).toBeGreaterThan(0);
	},
});

/** The people of the workspace load the code of their table when the list opens. */
export const People = meta.story({
	render: () => (
		<LazyPeopleList state={workspacePeopleState(readyPeople(peopleOf(PEOPLE)), undefined)} />
	),
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("table", { name: "People" }, { timeout: 5000 }),
		).toBeVisible();
	},
});

const retry = fn();

/** The work log waits in one shape: `WorkLogLoading` stands for its code and then for its work. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading activity…", undefined, { timeout: 5000 });
	},
});

/** The code is there and the read failed: the log offers a new try, and not a reload. */
export const Failed = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("Network down"), onRetry: retry },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("button", { name: "Retry" }, { timeout: 5000 }));
		await expect(retry).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("button", { name: "Reload page" })).toBeNull();
	},
});

/** The work log before its code arrives. */
export const CodeLoading = meta.story({
	render: () => <WorkLogLoading />,
	play: async ({ canvas }) => {
		await canvas.findByText("Loading activity…");
	},
});

/** The people before the code of their table arrives. */
export const PeopleLoading = meta.story({
	render: () => <PeopleListLoading />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Loading people" })).toBeVisible();
	},
});

/** What waits for the reader, before its code arrives. */
export const NeedsAttentionLoading = meta.story({
	render: () => <NeedsYouLoading />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Needs your attention" })).toBeVisible();
		await canvas.findByText("Loading open work…");
	},
});

/** The open work before its code arrives. */
export const OpenLoading = meta.story({
	render: () => (
		<div className="space-y-8">
			<OpenWorkLoading />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Assigned issues" })).toBeVisible();
		await waitFor(async () => {
			await expect(canvas.getAllByText("Loading open work…")).toHaveLength(2);
		});
	},
});

/** The sections of a person before their code arrives. The header of the person is already there. */
export const PersonLoading = meta.story({
	render: () => (
		<div className="space-y-8">
			<MemberSectionsLoading level={2} period={{ kind: "preset", preset: "90d" }} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Last 90 days" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Timeline" })).toBeVisible();
		await canvas.findByText("Loading activity…");
	},
});

/** The code of a list cannot load: its place says which list is missing, for each list of Work. */
export const Unavailable = meta.story({
	render: () => (
		<div className="space-y-4">
			{["activity", "people", "open work", "work that needs your attention"].map((what) => (
				<LazyPart key={what} part={gone} partProps={{}} what={what} />
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await waitFor(async () => {
			await expect(canvas.getAllByRole("alert")).toHaveLength(4);
		});
		await expect(canvas.getByText("We could not load people")).toBeVisible();
	},
});
