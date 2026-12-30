import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ada, OVERVIEW, readyOverview, WORK_LOG } from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { HeldCopy } from "@/stories/held-copy";

import { memberRepositoryState } from "./ActivityRepositories";
import { ActivityTiles } from "./ActivityTiles";
import type { CopyWorkActionProps } from "./CopyWorkAction";
import { PersonActivitySections } from "./PersonActivitySections";

const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: PersonActivitySections,
	decorators: [withStandardPage],
	args: {
		level: 2,
		period: { kind: "preset", preset: "90d" },
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} />,
		repositories: memberRepositoryState(readyOverview(OVERVIEW)),
		workLog: {
			status: "ready",
			stale: false,
			items: WORK_LOG,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
		subject: { people: "one", userId: ada.id },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const headings = canvas
			.getAllByRole("heading", { level: 2 })
			.map((heading) => heading.textContent);
		await expect(headings).toStrictEqual(["Last 90 days", "Repositories", "Timeline"]);
	},
});

/** The repositories wait for the counts; the period's title and the timeline do not. */
export const Loading = meta.story({
	args: {
		summary: <ActivityTiles state={{ status: "loading" }} />,
		repositories: undefined,
		workLog: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Repositories" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("heading", { name: "Timeline" })).toBeVisible();
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: {
		summary: (
			<ActivityTiles
				state={{ status: "error", pending: false, error: new Error("Network down"), onRetry }}
			/>
		),
		repositories: undefined,
		workLog: { status: "error", pending: false, error: new Error("Network down"), onRetry },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("alert")).toHaveLength(2);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

/** A public projection supplies one real repository and work without private account fields. */
export const PublicReads = meta.story({
	args: {
		summary: <p>Published activity in this period</p>,
		repositories: {
			status: "ready",
			stale: false,
			rows: OVERVIEW.repositories.slice(0, 1).map(({ repository, counts }) => ({
				rowKey: String(repository.id),
				repository,
				counts,
			})),
		},
		workLog: {
			status: "ready",
			stale: false,
			items: WORK_LOG.map(({ id, actions, lastOccurredAt, work }) => ({
				id,
				actions,
				lastOccurredAt,
				work: work && { reference: work.reference },
			})),
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
		},
	},
	play: async ({ canvas }) => {
		const repositories = canvas.getByRole("region", { name: "Repositories" });
		await expect(within(repositories).getByRole("table", { name: "Repositories" })).toBeVisible();
		await expect(within(repositories).getAllByRole("row")).toHaveLength(2);
		await expect(canvas.getByRole("heading", { name: "Timeline" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).not.toBeInTheDocument();
	},
});

export const RepositoriesLoading = meta.story({
	args: { repositories: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading repository counts…");
		await expect(canvas.queryByRole("table", { name: "Repositories" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("heading", { name: "Timeline" })).toBeVisible();
	},
});

export const RepositoriesFailed = meta.story({
	args: {
		repositories: {
			status: "error",
			pending: false,
			error: new Error("Network down"),
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load repository counts",
		);
		await expect(canvas.getByRole("heading", { name: "Timeline" })).toBeVisible();
	},
});

/** The other tools have no items in the range. */
export const NoOtherItems = meta.story({
	args: {
		workLog: {
			status: "ready",
			stale: false,
			period: { kind: "preset", preset: "90d" },
			workspaceSlug: "acme",
			items: WORK_LOG,
			sourceItems: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
	},
	render: (args) => (
		<HeldCopy copy={copy}>
			{(held) => (
				<PersonActivitySections
					{...args}
					workLog={args.workLog.status === "ready" ? { ...args.workLog, copy: held } : args.workLog}
				/>
			)}
		</HeldCopy>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy as text" }));
		await expect(copy.onOpenChange).toHaveBeenCalledWith(true);
		await expect(await screen.findByRole("dialog", { name: "Copy as text" })).toBeVisible();
	},
});
