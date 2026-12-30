import { Link } from "@tanstack/react-router";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ConnectionSyncStatus, IntegrationCatalogEntry } from "@/api/types.gen";
import { setupSource } from "@/areas/connections/lib/settings";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysAfter, daysBefore, minutesBefore } from "@/stories/story-clock";

import {
	WorkspaceConnectionList,
	type WorkspaceConnectionRow,
	type WorkspaceConnectionTool,
} from "./WorkspaceConnectionList";

const WORDS: Record<
	string,
	{ scope: IntegrationCatalogEntry["scope"]; add: string; rest: string }
> = {
	GITHUB: {
		scope: { one: "repository", many: "repositories" },
		add: "Add organization",
		rest: "to GitHub",
	},
	GITLAB: { scope: { one: "project", many: "projects" }, add: "Add group", rest: "to GitLab" },
	SLACK: { scope: { one: "channel", many: "channels" }, add: "Connect", rest: "Slack" },
	OUTLINE: { scope: { one: "collection", many: "collections" }, add: "Connect", rest: "Outline" },
};

function link(id: number) {
	return <Link to="." search={{ detail: [`connection:${id}`] }} resetScroll={false} />;
}

function row(
	kind: string,
	id: number,
	title: string,
	total: number,
	changes: {
		entry?: Partial<IntegrationCatalogEntry>;
		status?: Partial<ConnectionSyncStatus>;
		statusState?: WorkspaceConnectionRow["statusState"];
	} = {},
): WorkspaceConnectionRow {
	const reference = exampleReference({ provider: kind, kind: "tool", id: String(id), title });
	return {
		entry: {
			kind,
			reference,
			scope: WORDS[kind]?.scope,
			displayName: setupSource(kind).name,
			severalConnections: kind === "GITHUB" || kind === "GITLAB",
			nextAction: "SYNC",
			managedAtProvider: kind === "GITHUB",
			credentialsStored: kind !== "GITHUB",
			connectionId: id,
			connectionState: "ACTIVE",
			...changes.entry,
		},
		status: {
			connectionId: id,
			connectionState: "ACTIVE",
			kind,
			reference,
			health: "HEALTHY",
			resourceCounts: { total, errored: 0, pending: 0, stale: 0 },
			backfillSupported: true,
			freshness: "FRESH",
			lastSuccessfulSyncAt: minutesBefore(4),
			...changes.status,
		},
		statusState: changes.statusState ?? { status: "ready" },
		link: link(id),
	};
}

function tool(
	kind: string,
	connections: WorkspaceConnectionRow[],
	offered = true,
): WorkspaceConnectionTool {
	const { name, mark } = setupSource(kind);
	return {
		kind,
		name,
		mark,
		add: offered
			? {
					label: WORDS[kind]?.add ?? "Connect",
					rest: WORDS[kind]?.rest ?? name,
					link: <Link to="." search={{ detail: [`add:${kind}`] }} resetScroll={false} />,
				}
			: undefined,
		connections,
	};
}

const acme = row("GITHUB", 1, "acme", 14);
const labs = row("GITHUB", 2, "acme-labs", 9);
const platform = row("GITLAB", 3, "acme/platform", 22);
const research = row("GITLAB", 4, "acme/research", 6);
const slack = row("SLACK", 5, "Acme", 8);
const wiki = row("OUTLINE", 6, "Acme Wiki", 4);

/**
 * The connections of a workspace, by tool. Integrations shows it, and so does the second step of
 * creating a workspace. Each row opens its connection.
 */
const meta = preview.meta({
	component: WorkspaceConnectionList,
	parameters: { layout: "padded" },
	args: {
		tools: [
			tool("GITHUB", [acme, labs]),
			tool("GITLAB", [platform, research]),
			tool("SLACK", [slack], false),
			tool("OUTLINE", [wiki], false),
		],
	},
});

/** Two organizations and two groups. Each is a row of its tool, and each tool can take one more. */
export const SeveralConnections = meta.story({
	play: async ({ canvas }) => {
		const github = within(canvas.getByRole("region", { name: "GitHub" }));
		await expect(github.getAllByRole("listitem")).toHaveLength(2);
		await expect(github.getByRole("link", { name: /acme-labs/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/connection(?::|%3A)2/u),
		);
		await expect(github.getByRole("link", { name: "Add organization to GitHub" })).toBeVisible();
		const slackTool = within(canvas.getByRole("region", { name: "Slack" }));
		await expect(slackTool.queryByRole("link", { name: /^Connect/u })).toBeNull();
	},
});

/** A new workspace: each tool that the instance offers, with its way to connect. */
export const NoConnections = meta.story({
	args: {
		tools: [tool("GITHUB", []), tool("GITLAB", []), tool("SLACK", []), tool("OUTLINE", [])],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("listitem")).toBeNull();
		await expect(canvas.getByRole("link", { name: "Add group to GitLab" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Connect Slack" })).toBeVisible();
	},
});

export const OneConnection = meta.story({
	args: { tools: [tool("GITHUB", [acme]), tool("GITLAB", []), tool("SLACK", [])] },
});

/** The row names the problem and its one next step. The other connection of the tool is not affected. */
export const WithAProblem = meta.story({
	args: {
		tools: [
			tool("GITLAB", [
				row("GITLAB", 3, "acme/platform", 22, {
					entry: {
						nextAction: "NONE",
						noActionReason: "PROBLEM",
						problem: {
							type: "CREDENTIAL_REFUSED",
							action: "REPLACE_TOKEN",
							since: minutesBefore(50),
						},
					},
					status: { health: "FAILED" },
				}),
				research,
			]),
		],
	},
	play: async ({ canvas }) => {
		const failing = canvas.getByRole("link", { name: /acme\/platform/u });
		await expect(failing).toHaveTextContent("Replace token");
		await expect(canvas.getByRole("link", { name: /acme\/research/u })).toHaveTextContent(
			"Last synced",
		);
	},
});

/** The first sync of a new connection, beside one that is up to date. */
export const StillImporting = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				acme,
				row("GITHUB", 2, "acme-labs", 9, {
					status: {
						lastSuccessfulSyncAt: undefined,
						activeJob: {
							id: 11,
							type: "INITIAL",
							trigger: "SYSTEM",
							status: "RUNNING",
							cancelRequested: false,
							createdAt: minutesBefore(2),
							startedAt: minutesBefore(2),
							itemsProcessed: 4,
							itemsTotal: 10,
						},
					},
				}),
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /acme-labs/u })).toHaveTextContent("40%");
	},
});

/** An admin disconnected one of two. Its row stays until its data is erased. */
export const OneOfTwoDisconnected = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				acme,
				row("GITHUB", 2, "acme-labs", 9, {
					entry: {
						connectionState: "DISCONNECTED",
						nextAction: "RECONNECT",
						eraseAfter: daysAfter(3),
					},
				}),
			]),
		],
	},
	play: async ({ canvas }) => {
		const ended = canvas.getByRole("link", { name: /acme-labs/u });
		await expect(ended).toHaveTextContent("Disconnected · Data deletion scheduled for");
		await expect(ended).toHaveTextContent("Reconnect");
		await expect(canvas.getByRole("link", { name: /acme(?!-)/u })).toHaveTextContent("Last synced");
	},
});

/** Some repositories failed or are behind. The row keeps both counts. */
export const ErroredAndStale = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				row("GITHUB", 1, "acme", 14, {
					status: {
						health: "DEGRADED",
						freshness: "STALE",
						lastSuccessfulSyncAt: daysBefore(2),
						resourceCounts: { total: 14, errored: 2, pending: 0, stale: 3 },
					},
				}),
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/2 with sync errors/u)).toBeVisible();
		await expect(canvas.getByText(/3 out of date/u)).toBeVisible();
	},
});

export const SyncStateLoading = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				row("GITHUB", 1, "acme", 14, { status: undefined, statusState: { status: "loading" } }),
			]),
		],
	},
});

export const SyncStateFailed = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				{
					...acme,
					status: undefined,
					statusState: {
						status: "error",
						error: new Error("503"),
						onRetry: () => undefined,
						pending: false,
					},
				},
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load sync status")).toBeVisible();
	},
});

/** The instance turned the tool off. Its connection stays, and no other can be added. */
export const ToolNotEnabled = meta.story({
	args: {
		tools: [
			tool(
				"SLACK",
				[
					row("SLACK", 5, "Acme", 8, {
						entry: { nextAction: "NONE", noActionReason: "NOT_ENABLED" },
					}),
				],
				false,
			),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not enabled on this instance")).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
