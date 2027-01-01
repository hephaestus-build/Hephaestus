import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import {
	DISCONNECTED_BEHIND,
	disconnectedStatus,
	disconnectProps,
	firstImport,
	historyProps,
	levelCleanup,
	levelPath,
	levelReviews,
	levelToken,
	levelTool,
	OverIntegrations,
	REFUSED_BEHIND,
	statusProps,
	STOPPED_AT,
	stoppedSync,
} from "./connection-level-fixtures";
import { WorkspaceConnectionCleanups } from "./WorkspaceConnectionCleanups";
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

/** The list behind the level says the same as the level. */
function behind(changes: Parameters<typeof levelTool>[3]) {
	const tool = levelTool("GITLAB", "acme/platform", { one: "project", many: "projects" }, changes);
	return function LevelOverList(args: Parameters<typeof WorkspaceGitLabConnection>[0]) {
		return (
			<OverIntegrations tool={tool} level={args.level}>
				{(level) => <WorkspaceGitLabConnection {...args} level={level} />}
			</OverIntegrations>
		);
	};
}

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

/**
 * GitLab refuses the token: after the message and the time of the last sync, the field for a new
 * token stands before the projects. Nothing on the level says that a sync runs or comes.
 */
export const TokenRefused = meta.story({
	render: behind(REFUSED_BEHIND),
	args: {
		...stoppedSync(gitlab, "GitLab"),
		notice: {
			entry: { kind: "GITLAB", displayName: "GitLab" },
			problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN", since: STOPPED_AT },
		},
		projects: projects([api, web, docs].map((entry) => ({ ...entry, updatedAt: STOPPED_AT }))),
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
		await expect(panel.queryByText(/next run/iu)).toBeNull();
		await expect(panel.queryByText("Active")).toBeNull();
		await expect(panel.getByText("Paused")).toBeVisible();
		await expect(panel.queryByRole("button", { name: /sync now/iu })).toBeNull();
		await expect(panel.getByText("Reviews wait until the connection syncs again.")).toBeVisible();
	},
});

/**
 * Another workspace uses the same token. The token still works, so the sync and the reviews go on,
 * and the field for a separate token stands before the projects.
 */
export const TokenShared = meta.story({
	args: {
		notice: {
			entry: { kind: "GITLAB", displayName: "GitLab" },
			problem: { type: "CREDENTIAL_SHARED", action: "REPLACE_TOKEN", since: daysBefore(1) },
		},
		tokenRequired: true,
		token: levelToken(gitlab, { mustReplace: true }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Another workspace uses the same token")).toBeVisible();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places.slice(0, 2)).toEqual(["Access token", "Projects"]);
		await expect(panel.getByRole("button", { name: /sync now/iu })).toBeEnabled();
		await expect(panel.getByText("Hephaestus can read these projects.")).toBeVisible();
		await expect(
			panel.getByRole("switch", { name: "May Hephaestus comment in these projects?" }),
		).toBeEnabled();
	},
});

/** The list of projects did not load. The rest of the level stays, and the reviews claim no reader. */
export const ProjectsNotLoaded = meta.story({
	args: {
		projects: {
			...projects([]),
			state: {
				status: "error",
				pending: false,
				onRetry: fn(),
				error: new Error("503 Service Unavailable"),
			},
		},
		reviews: levelReviews("GitLab", { reading: "unavailable" }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Couldn’t load the projects")).toBeVisible();
		await expect(panel.getByText("We could not confirm what Hephaestus can read.")).toBeVisible();
		await expect(panel.getByRole("heading", { name: "Access token" })).toBeVisible();
	},
});

/** GitLab did not confirm that an old webhook is gone. The part stands after the way out. */
export const RemovalNotConfirmed = meta.story({
	args: {
		cleanup: (
			<WorkspaceConnectionCleanups
				state={{ status: "ready", cleanups: [levelCleanup("GITLAB")] }}
				onRelease={fn(async () => undefined)}
			/>
		),
	},
	play: async () => {
		const drawer = await settledDrawerPanel();
		await expect(within(drawer).getByText("Provider resource cleanup")).toBeVisible();
		const text = drawer.textContent;
		await expect(text.indexOf("Provider resource cleanup")).toBeGreaterThan(
			text.lastIndexOf("Disconnect GitLab"),
		);
	},
});

/** The workspace disconnected GitLab and its data is still there: a new token connects it again. */
export const Disconnected = meta.story({
	render: behind(DISCONNECTED_BEHIND),
	args: {
		notice: undefined,
		status: disconnectedStatus(gitlab),
		projects: undefined,
		reviews: undefined,
		tokenRequired: true,
		token: levelToken(gitlab, { nextAction: "RECONNECT" }),
		history: undefined,
		disconnect: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("GitLab is disconnected.")).toBeVisible();
		await expect(panel.getByLabelText("New access token")).toBeVisible();
		// An empty field sends nothing. The button stays in the tab order and says that it is disabled.
		await expect(panel.getByRole("button", { name: "Reconnect GitLab" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(panel.getAllByRole("heading", { level: 3 })).toHaveLength(1);
	},
});

/** The data of the disconnected connection is being erased. Nothing can connect until it is gone. */
export const Erasing = meta.story({
	render: behind({ ...DISCONNECTED_BEHIND, nextAction: "NONE", noActionReason: "ERASING" }),
	args: {
		...Disconnected.input.args,
		erasing: true,
		tokenRequired: false,
		token: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Hephaestus is still erasing the data")).toBeVisible();
		await expect(panel.queryByRole("heading", { level: 3 })).toBeNull();
		await expect(panel.queryByRole("button", { name: /reconnect/iu })).toBeNull();
	},
});

/** Long names of the group and its projects wrap, and the page does not scroll sideways. */
export const LongNames = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		account: "international-research-collaboration/distributed-systems-engineering-platform",
		projects: projects([
			project(
				"international-research-collaboration/distributed-systems-engineering-platform/asynchronous-export-pipeline-service",
			),
			project("international-research-collaboration/distributed-systems-engineering-platform/web", {
				state: "paused",
				can: ["resume", "end"],
			}),
		]),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByRole("link", { name: /asynchronous-export-pipeline-service/u }),
		).toBeVisible();
		await expectNoPageOverflow();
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

/** The connection is on its way: the level names its tool and claims nothing else. */
export const Loading = meta.story({
	args: {
		account: undefined,
		loading: true,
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
		loading: false,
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
