import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import {
	disconnectProps,
	firstImport,
	historyProps,
	levelPath,
	levelReviews,
	levelToken,
	levelTool,
	OverIntegrations,
	statusProps,
} from "./connection-level-fixtures";
import type { ConnectionEntry } from "./WorkspaceConnectionEntries";
import { WorkspaceGitLabConnection } from "./WorkspaceGitLabConnection";

const gitlab = levelTool("GITLAB", "acme/platform", { one: "project", many: "projects" });

function project(path: string, changes: Partial<ConnectionEntry> = {}): ConnectionEntry {
	return {
		nativeId: path,
		name: path.split("/").at(-1) ?? path,
		path,
		url: `https://gitlab.example.com/${path}`,
		state: "reading",
		updatedAt: minutesBefore(4),
		can: ["pause"],
		...changes,
	};
}

const api = project("acme/platform/api", { historySince: new Date(2024, 2, 3) });
const web = project("acme/platform/web");
const docs = project("acme/platform/docs", { state: "paused", can: ["resume", "end"] });
const importing = [
	project("acme/platform/api", { state: "importing", progress: 40, updatedAt: undefined }),
	project("acme/platform/web", { state: "waiting", updatedAt: undefined }),
	project("acme/platform/docs", { state: "waiting", updatedAt: undefined }),
];

function projects(entries: readonly ConnectionEntry[]) {
	return {
		state: { status: "ready" },
		entries,
		newProjects: { included: false, pending: false, onChange: fn() },
		pendingId: undefined,
		onPause: fn(),
		onResume: fn(),
		onAct: fn(),
		ending: { status: "loading" },
		onEndingChange: fn(),
		onEnd: fn(),
		addOpen: false,
		onAddOpenChange: fn(),
		available: { status: "loading" },
		onInclude: fn(async () => []),
	} as const;
}

/**
 * One GitLab group of a workspace, from the first sync to the first merge request that Hephaestus
 * saw. The level has the places of every connection, in the same order: what is wrong, how current
 * the work is, what Hephaestus reads, what it may do, the token, the history and the way out.
 */
const meta = preview.meta({
	component: WorkspaceGitLabConnection,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: {
		level: { path: levelPath() },
		tool: gitlab,
		account: "acme/platform",
		notice: { entry: { kind: "GITLAB", displayName: "GitLab" } },
		status: statusProps(gitlab),
		projects: projects([api, web, docs]),
		reviews: levelReviews("GitLab"),
		token: levelToken(gitlab),
		history: historyProps(),
		disconnect: disconnectProps(gitlab, "GITLAB"),
	},
	argTypes: {
		reviews: { control: false },
		token: { control: false },
		cleanup: { control: false },
	},
	render: (args) => (
		<OverIntegrations tool={gitlab} level={args.level}>
			{(level) => <WorkspaceGitLabConnection {...args} level={level} />}
		</OverIntegrations>
	),
});

/** The connection works: Hephaestus reads three projects and has seen a merge request. */
export const FirstMergeRequestArrived = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: "acme/platform" })).toBeVisible();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places).toEqual([
			"Projects",
			"Reviews",
			"Access token",
			"Sync history",
			"Disconnect GitLab",
		]);
		await expect(panel.getByText("Retry the export when the queue is full")).toBeVisible();
	},
});

/** Right after the token was accepted: the first import runs and nothing can be reviewed yet. */
export const FirstSync = meta.story({
	args: {
		status: {
			...statusProps(gitlab, { lastSuccessfulSyncAt: undefined, activeJob: firstImport }),
			syncRun: { job: firstImport, historyHref: "#connection-sync-history" },
		},
		projects: projects(importing),
		reviews: levelReviews("GitLab", {
			reading: "waiting",
			permission: { status: "ready", reviewsEnabled: false, enabled: false },
			latest: { status: "ready" },
		}),
		history: historyProps([firstImport]),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Waiting for the first sync.")).toBeVisible();
		await expect(
			panel.getByRole("group", { name: "May Hephaestus comment in these projects?" }),
		).toBeVisible();
	},
});

/** GitLab refuses the token: the message and the field for a new one stand before everything else. */
export const TokenRefused = meta.story({
	args: {
		notice: {
			entry: { kind: "GITLAB", displayName: "GitLab" },
			problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN", since: daysBefore(2) },
		},
		status: {
			...statusProps(gitlab, {
				health: "FAILED",
				freshness: "STALE",
				lastSuccessfulSyncAt: daysBefore(2),
				lastEventProcessedAt: daysBefore(2),
			}),
			nextAction: "NONE",
		},
		reviews: levelReviews("GitLab", { reading: "unavailable" }),
		tokenRequired: true,
		token: levelToken(gitlab, { mustReplace: true }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("GitLab no longer accepts this token")).toBeVisible();
		await expect(panel.getByLabelText("New access token")).toBeVisible();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places.slice(0, 2)).toEqual(["Access token", "Projects"]);
	},
});

/** The way out asks first, and says what goes and what stays. */
export const Disconnect = meta.story({
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Disconnect GitLab…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		await expectSettledVisible(dialog);
		await expect(args.disconnect.onDisconnect).not.toHaveBeenCalled();
	},
});

/** The connection is on its way: the level keeps its places and claims nothing. */
export const Loading = meta.story({
	args: {
		account: undefined,
		notice: undefined,
		status: { ...statusProps(gitlab), status: undefined, state: { status: "loading" } },
		projects: undefined,
		reviews: undefined,
		token: undefined,
		history: undefined,
		disconnect: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { level: 3 })).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		...Loading.input.args,
		status: {
			...statusProps(gitlab),
			status: undefined,
			state: {
				status: "error",
				pending: false,
				onRetry: fn(),
				failedQuery: "connection",
				error: new Error("503 Service Unavailable"),
			},
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText(/couldn’t load the gitlab connection/iu)).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Projects" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Projects" })).toBeVisible();
	},
});
