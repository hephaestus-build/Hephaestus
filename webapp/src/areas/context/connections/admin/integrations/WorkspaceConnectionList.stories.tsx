import { Link } from "@tanstack/react-router";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ConnectionDetail, ConnectionProgress } from "@/api/types.gen";
import { setupByProvider } from "@/domain/integrations/setup";
import { toolSource } from "@/domain/integrations/tools";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysAfter, daysBefore, minutesBefore } from "@/stories/story-clock";

import {
	WorkspaceConnectionList,
	type WorkspaceConnectionRow,
	type WorkspaceConnectionTool,
} from "./WorkspaceConnectionList";

function link(id: number) {
	return <Link to="." search={{ detail: [`connection:${id}`] }} resetScroll={false} />;
}

function row(
	kind: string,
	id: number,
	title: string,
	total: number,
	changes: {
		connection?: Partial<ConnectionDetail>;
		progress?: Partial<ConnectionProgress>;
	} = {},
): WorkspaceConnectionRow {
	return {
		connection: {
			id,
			kind,
			family: "SCM",
			reference: exampleReference({ provider: kind, kind: "tool", id: String(id), title }),
			displayName: toolSource(kind).name,
			state: "ACTIVE",
			nextAction: "SYNC",
			managedAtProvider: kind === "GITHUB",
			credentialsStored: kind !== "GITHUB",
			etag: `"${id}"`,
			createdAt: daysBefore(30),
			updatedAt: daysBefore(1),
			progress: {
				included: { total, errored: 0, pending: 0, stale: 0 },
				lastSuccessfulSyncAt: minutesBefore(4),
				...changes.progress,
			},
			...changes.connection,
		},
		link: link(id),
	};
}

function tool(
	kind: string,
	connections: WorkspaceConnectionRow[],
	offered = true,
): WorkspaceConnectionTool {
	const { name, mark } = toolSource(kind);
	const setup = setupByProvider.get(kind);
	return {
		kind,
		name,
		mark,
		scope: setup?.scope ?? { one: "resource", many: "resources" },
		offers: setup?.offers,
		add:
			offered && setup?.add
				? {
						...setup.add,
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

/** A new workspace: each tool that the instance offers, what it brings, and its way to connect. */
export const NoConnections = meta.story({
	args: {
		tools: [
			tool("GITHUB", []),
			tool("GITLAB", []),
			tool("SLACK", []),
			tool("OUTLINE", []),
			tool("FIGMA", []),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("listitem")).toBeNull();
		await expect(
			within(canvas.getByRole("region", { name: "Figma" })).getByText(
				"Designs and boards in Work, and reviews of the files you choose.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Add group to GitLab" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Connect Slack" })).toBeVisible();
	},
});

/** Two Outline servers. Each is its own row, and one more can be connected. */
export const TwoOutlineConnections = meta.story({
	args: {
		tools: [tool("OUTLINE", [wiki, row("OUTLINE", 7, "Acme Handbook", 2)])],
	},
	play: async ({ canvas }) => {
		const outline = within(canvas.getByRole("region", { name: "Outline" }));
		await expect(outline.getAllByRole("listitem")).toHaveLength(2);
		await expect(outline.getByRole("link", { name: "Connect Outline" })).toBeVisible();
	},
});

/** A connected tool shows its connection. Only a tool without one says what it brings. */
export const OneConnection = meta.story({
	args: { tools: [tool("GITHUB", [acme]), tool("GITLAB", []), tool("SLACK", [])] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/pull requests/u)).toBeNull();
		await expect(canvas.getByText(/merge requests/u)).toBeVisible();
	},
});

/** The row names the problem and its one next step. The other connection of the tool is not affected. */
export const WithAProblem = meta.story({
	args: {
		tools: [
			tool("GITLAB", [
				row("GITLAB", 3, "acme/platform", 22, {
					connection: {
						nextAction: "NONE",
						noActionReason: "PROBLEM",
						problem: {
							type: "CREDENTIAL_REFUSED",
							action: "REPLACE_TOKEN",
							since: minutesBefore(50),
						},
					},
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

/** An admin paused the connection. The row says since when, and the other connection goes on. */
export const Paused = meta.story({
	args: {
		tools: [
			tool("GITLAB", [
				row("GITLAB", 3, "acme/platform", 22, {
					connection: {
						nextAction: "NONE",
						noActionReason: "PAUSED",
						pause: { since: minutesBefore(20), by: "Ada Lovelace" },
					},
				}),
				research,
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /acme\/platform/u })).toHaveTextContent(
			"Paused 20 minutes ago",
		);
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
					progress: {
						lastSuccessfulSyncAt: undefined,
						activeJob: {
							id: 11,
							type: "INITIAL",
							status: "RUNNING",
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
					connection: {
						state: "DISCONNECTED",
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
					progress: {
						lastSuccessfulSyncAt: daysBefore(2),
						included: { total: 14, errored: 2, pending: 0, stale: 3 },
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

/** A sync that waits for a server. */
export const SyncQueued = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				row("GITHUB", 1, "acme", 14, {
					progress: { activeJob: { id: 12, type: "RECONCILIATION", status: "PENDING" } },
				}),
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reconciliation queued")).toBeVisible();
	},
});

/** A connection that no sync has completed for yet. */
export const NotSyncedYet = meta.story({
	args: {
		tools: [
			tool("GITHUB", [
				row("GITHUB", 1, "acme", 0, { progress: { lastSuccessfulSyncAt: undefined } }),
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Waiting for first sync")).toBeVisible();
	},
});

/** The server sent no progress. The row does not say "never" and shows no count. */
export const ProgressNotKnown = meta.story({
	args: {
		tools: [
			tool("GITHUB", [row("GITHUB", 1, "acme", 14, { connection: { progress: undefined } })]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Sync status not known")).toBeVisible();
		await expect(canvas.queryByText(/repositories/u)).toBeNull();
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
						connection: { nextAction: "NONE", noActionReason: "NOT_ENABLED" },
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
