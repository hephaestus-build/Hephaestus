import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import {
	DISCONNECTED_BEHIND,
	disconnectedStatus,
	disconnectProps,
	firstImport,
	historyProps,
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
import type { ConnectionEntry } from "./WorkspaceConnectionEntries";
import { WorkspaceGitHubConnection } from "./WorkspaceGitHubConnection";

const github = levelTool("GITHUB", "acme", { one: "repository", many: "repositories" });
const INSTALLATION_URL = "https://github.com/organizations/acme/settings/installations/42";

function repository(path: string, changes: Partial<ConnectionEntry> = {}): ConnectionEntry {
	return {
		nativeId: path,
		name: path,
		url: `https://github.com/${path}`,
		state: "reading",
		updatedAt: minutesBefore(4),
		can: [],
		...changes,
	};
}

const api = repository("acme/api", { historySince: new Date(2024, 2, 3) });
const web = repository("acme/web");
const importing = [
	repository("acme/api", { state: "importing", progress: 40, updatedAt: undefined }),
	repository("acme/web", { state: "waiting", updatedAt: undefined }),
];

function repositories(entries: readonly ConnectionEntry[], chosenInGitHub = true) {
	return {
		state: { status: "ready" },
		entries,
		chosenInGitHub,
		pendingId: undefined,
		onAct: fn(),
		ending: { status: "loading" },
		onEndingChange: fn(),
		onEnd: fn(),
		onAdd: fn(async () => undefined),
	} as const;
}

/**
 * One GitHub organization of a workspace, from the first sync to the first pull request that
 * Hephaestus saw. An installation of the GitHub App chooses its repositories in GitHub and holds the
 * access itself. A connection with a token chooses them here and shows the token.
 */
const meta = preview.meta({
	component: WorkspaceGitHubConnection,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: {
		level: { path: levelPath() },
		tool: github,
		account: "acme",
		notice: { entry: { kind: "GITHUB", displayName: "GitHub" } },
		status: statusProps(github),
		repositories: repositories([api, web]),
		installationUrl: INSTALLATION_URL,
		reviews: levelReviews("GitHub"),
		history: historyProps(),
		disconnect: disconnectProps(github, "GITHUB_APP"),
	},
	argTypes: {
		reviews: { control: false },
		token: { control: false },
		cleanup: { control: false },
	},
	render: (args) => (
		<OverIntegrations tool={github} level={args.level}>
			{(level) => <WorkspaceGitHubConnection {...args} level={level} />}
		</OverIntegrations>
	),
});

/** The list behind the level says the same as the level. */
function behind(changes: Parameters<typeof levelTool>[3]) {
	const tool = levelTool("GITHUB", "acme", { one: "repository", many: "repositories" }, changes);
	return function LevelOverList(args: Parameters<typeof WorkspaceGitHubConnection>[0]) {
		return (
			<OverIntegrations tool={tool} level={args.level}>
				{(level) => <WorkspaceGitHubConnection {...args} level={level} />}
			</OverIntegrations>
		);
	};
}

/** The GitHub App is installed: Hephaestus reads two repositories and has seen a pull request. */
export const FirstPullRequestArrived = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: "acme" })).toBeVisible();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places).toEqual(["Repositories", "Reviews", "Sync history", "Disconnect GitHub"]);
		await expect(panel.getByRole("link", { name: /^Manage in GitHub/u })).toHaveAttribute(
			"href",
			INSTALLATION_URL,
		);
		await expect(panel.queryByRole("button", { name: /^(?:Pause|Resume|Remove)/u })).toBeNull();
	},
});

/** Right after the installation: the first import runs and nothing can be reviewed yet. */
export const FirstSync = meta.story({
	args: {
		status: {
			...statusProps(github, { lastSuccessfulSyncAt: undefined, activeJob: firstImport }),
			syncRun: { job: firstImport, historyHref: "#connection-sync-history" },
		},
		repositories: repositories(importing),
		reviews: levelReviews("GitHub", {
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
			panel.getByRole("group", { name: "May Hephaestus comment in these repositories?" }),
		).toBeVisible();
	},
});

/** The installation gives access to no repository yet. The next step is in GitHub. */
export const NoRepositoryChosen = meta.story({
	args: {
		status: statusProps(github, {
			lastSuccessfulSyncAt: undefined,
			resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
		}),
		repositories: repositories([]),
		reviews: levelReviews("GitHub", { reading: "empty", latest: { status: "ready" } }),
		history: historyProps([]),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Choose the repositories in GitHub.")).toBeVisible();
		// The empty list offers its one next step. The heading does not repeat it.
		await expect(panel.getAllByRole("link", { name: /in GitHub/u })).toHaveLength(1);
		await expect(panel.getByRole("link", { name: /^Choose in GitHub/u })).toHaveAttribute(
			"href",
			INSTALLATION_URL,
		);
		await expect(panel.getByText("Choose repositories to review.")).toBeVisible();
	},
});

/** A connection with a token: the repositories are chosen here, and the token has its own place. */
export const WithAToken = meta.story({
	args: {
		repositories: repositories(
			[
				repository("acme/api", { can: ["end"], historySince: new Date(2024, 2, 3) }),
				repository("acme/web", { can: ["end"] }),
			],
			false,
		),
		installationUrl: undefined,
		token: levelToken(github),
		disconnect: disconnectProps(github, "GITHUB_TOKEN"),
	},
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places).toEqual([
			"Repositories",
			"Reviews",
			"Personal access token",
			"Sync history",
			"Disconnect GitHub",
		]);
		// GitHub does not tell Hephaestus when a token expires.
		await expect(panel.getByText(/can’t show this token’s expiration date/u)).toBeVisible();
		await userEvent.type(panel.getByLabelText("Add a repository"), "acme/docs{Enter}");
		await expect(args.repositories.onAdd).toHaveBeenCalledWith("acme/docs");
	},
});

/**
 * GitHub refuses the token: after the message and the time of the last sync, the field for a new
 * token stands before the repositories. Nothing on the level says that a sync runs or comes.
 */
export const TokenRefused = meta.story({
	render: behind(REFUSED_BEHIND),
	args: {
		...WithAToken.input.args,
		...stoppedSync(github, "GitHub"),
		notice: {
			entry: { kind: "GITHUB", displayName: "GitHub" },
			problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN", since: STOPPED_AT },
		},
		repositories: repositories(
			[
				repository("acme/api", { can: ["end"], updatedAt: STOPPED_AT }),
				repository("acme/web", { can: ["end"], updatedAt: STOPPED_AT }),
			],
			false,
		),
		tokenRequired: true,
		token: levelToken(github, { mustReplace: true }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("GitHub no longer accepts this token")).toBeVisible();
		await expect(panel.getByLabelText("New personal access token")).toBeVisible();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places.slice(0, 2)).toEqual(["Personal access token", "Repositories"]);
		await expect(panel.queryByText(/next run/iu)).toBeNull();
		await expect(panel.queryByText("Active")).toBeNull();
		await expect(panel.getByText("Reviews wait until the connection syncs again.")).toBeVisible();
		// The one solid button of the level is the one that the connection waits for.
		await expect(panel.getByRole("button", { name: "Add repository" })).toHaveAttribute(
			"data-variant",
			"outline",
		);
	},
});

/**
 * The app was removed or the workspace disconnected: one step connects GitHub again. A disconnected
 * connection has no sync status and no history, so the level shows neither.
 */
export const Disconnected = meta.story({
	render: behind(DISCONNECTED_BEHIND),
	args: {
		notice: undefined,
		status: disconnectedStatus(github),
		reconnect: { reference: github.reference, onReconnect: fn(), pending: false },
		repositories: undefined,
		installationUrl: undefined,
		reviews: undefined,
		history: undefined,
		disconnect: undefined,
	},
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "GitHub is disconnected" })).toBeVisible();
		// The step says it once.
		await expect(panel.getAllByText(/GitHub is disconnected/u)).toHaveLength(1);
		await expect(panel.queryByRole("button", { name: /sync now/iu })).toBeNull();
		await userEvent.click(panel.getByRole("button", { name: "Reconnect GitHub" }));
		await expect(args.reconnect?.onReconnect).toHaveBeenCalledOnce();
	},
});

/** The way out asks first, and says what goes and what stays. */
export const Disconnect = meta.story({
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Disconnect GitHub…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitHub?" });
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
		status: { ...statusProps(github), status: undefined, state: { status: "loading" } },
		repositories: undefined,
		installationUrl: undefined,
		reviews: undefined,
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
			...statusProps(github),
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
		await expect(panel.getByText(/couldn’t load the github connection/iu)).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Repositories" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Repositories" })).toBeVisible();
	},
});
