import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ada, OVERVIEW, readyOverview, WORK_LOG } from "@/stories/activity-story-data";
import { withProvider, withStandardPage } from "@/stories/decorators";

import { ActivityTiles } from "./ActivityTiles";
import type { CopyWorkActionProps } from "./CopyWorkAction";
import { memberRepositoryState, PersonActivitySections } from "./PersonActivitySections";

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
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} providerType="GITHUB" />,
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
		providerType: "GITHUB",
		subject: { people: "one", login: ada.login },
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
		summary: <ActivityTiles state={{ status: "loading" }} providerType="GITHUB" />,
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
				providerType="GITHUB"
			/>
		),
		repositories: undefined,
		workLog: { status: "error", pending: false, error: new Error("Network down"), onRetry },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("alert")).toHaveLength(2);
	},
});

export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} providerType="GITLAB" />,
	},
});

export const GitLabDark = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		summary: <ActivityTiles state={readyOverview(OVERVIEW)} providerType="GITLAB" />,
	},
	globals: { theme: "dark" },
});

export const Dark = meta.story({ globals: { theme: "dark" } });

/** A public projection supplies one real repository and work without private account fields. */
export const PublicReads = meta.story({
	args: {
		summary: <p>Published activity in this range</p>,
		repositories: {
			status: "ready",
			stale: false,
			rows: OVERVIEW.repositories.slice(0, 1).map(({ repository, counts }) => ({
				rowKey: String(repository.id),
				repository: { key: repository.key, name: repository.name },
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
				work: work && {
					type: work.type,
					number: work.number,
					title: work.title,
					state: work.state,
					isDraft: work.isDraft,
					htmlUrl: work.htmlUrl,
					repository: work.repository && { name: work.repository.name },
				},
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
