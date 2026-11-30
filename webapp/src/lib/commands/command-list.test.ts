import { describe, expect, it } from "vitest";

import { type Command, type CommandListInputs, commandList } from "./command-list";

const acme = { displayName: "Acme", workspaceSlug: "acme" };
const globex = { displayName: "Globex", workspaceSlug: "globex" };

const member: CommandListInputs = {
	workspaces: [acme, globex],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: false,
	isOwner: false,
	isAppAdmin: false,
	showConversation: true,
	returnTo: "/w/acme/teams",
};

const ADMINISTRATION = [
	"practice-reviews",
	"practice-setup",
	"review-settings",
	"scans",
	"members",
	"team-setup",
	"integrations",
	"workspace-ai-models",
	"workspace-ai-usage",
	"workspace-audit-log",
	"workspace-settings",
];
const EVERYONE = [
	"toggle-sidebar",
	"send-product-feedback",
	"theme-light",
	"theme-dark",
	"theme-system",
];

function idsIn(commands: Command[], group: Command["group"]): string[] {
	return commands.filter((command) => command.group === group).map((command) => command.id);
}

function linkOf(commands: Command[], id: string) {
	const command = commands.find((candidate) => candidate.id === id);
	return command?.kind === "page" ? command.link : undefined;
}

describe("commandList", () => {
	it("gives a member their own pages and the workspace's, and no administration", () => {
		const commands = commandList(member);
		expect(idsIn(commands, "You")).toStrictEqual([
			"practice-profile",
			"activity",
			"ask-hephaestus",
		]);
		expect(idsIn(commands, "Workspace")).toStrictEqual([
			"practices-across-the-workspace",
			"workspace-activity",
			"teams",
		]);
		expect(idsIn(commands, "Administration")).toStrictEqual([]);
		expect(idsIn(commands, "Instance administration")).toStrictEqual([]);
		expect(idsIn(commands, "Settings")).toStrictEqual(["ai-choice", "user-settings"]);
		expect([...idsIn(commands, "Actions"), ...idsIn(commands, "Change theme")]).toStrictEqual(
			EVERYONE,
		);
		expect(linkOf(commands, "activity")).toStrictEqual({
			to: "/w/$workspaceSlug/activity",
			params: { workspaceSlug: "acme" },
		});
	});

	it("names each page as the sidebar does", () => {
		const labels = Object.fromEntries(
			commandList({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true }).map((command) => [
				command.id,
				command.label,
			]),
		);
		expect(labels).toMatchObject({
			"ask-hephaestus": "Ask Hephaestus",
			"practices-across-the-workspace": "Practices across the workspace",
			"practice-reviews": "Practice reviews",
			"workspace-ai-models": "AI models",
			"instance-ai-usage": "AI usage",
			"instance-audit-log": "Audit log",
			"ai-choice": "Your AI choice",
			"user-settings": "User settings",
			"send-product-feedback": "Send feedback about Hephaestus",
		});
	});

	it("adds the workspace administration for an admin, without the owner's page", () => {
		const commands = commandList({ ...member, isAdmin: true });
		expect(idsIn(commands, "Administration")).toStrictEqual(ADMINISTRATION);
		expect(linkOf(commands, "practice-reviews")).toStrictEqual({
			to: "/w/$workspaceSlug/admin/practices/reviews/overview",
			params: { workspaceSlug: "acme" },
		});
	});

	it("adds member onboarding for the owner", () => {
		const commands = commandList({ ...member, isAdmin: true, isOwner: true });
		expect(idsIn(commands, "Administration")).toStrictEqual([
			...ADMINISTRATION.slice(0, 6),
			"member-onboarding",
			...ADMINISTRATION.slice(6),
		]);
	});

	it("adds the instance administration for an instance admin, keeping the workspace in view", () => {
		const commands = commandList({ ...member, isAppAdmin: true });
		expect(idsIn(commands, "Administration")).toStrictEqual([]);
		expect(idsIn(commands, "Instance administration")).toStrictEqual([
			"instance-administration",
			"provider-removals",
			"users",
			"person-data",
			"support-shares",
			"research-datasets",
			"instance-workspaces",
			"github-installations",
			"login-providers",
			"practice-catalog",
			"reports",
			"instance-ai-models",
			"instance-ai-usage",
			"instance-audit-log",
			"instance-settings",
		]);
		expect(linkOf(commands, "users")).toStrictEqual({
			to: "/admin/users",
			search: { chromeWorkspace: "acme" },
		});
	});

	it("offers only settings and actions without a workspace", () => {
		const commands = commandList({
			...member,
			workspaces: [],
			activeWorkspace: undefined,
			// The workspace roles are false without a workspace; these prove that the list does not read them.
			isAdmin: true,
			isOwner: true,
		});
		expect(commands.map((command) => command.id)).toStrictEqual(["user-settings", ...EVERYONE]);
		expect(linkOf(commands, "user-settings")).toStrictEqual({
			to: "/settings",
			search: { chromeWorkspace: undefined },
		});
	});

	it("leaves out the practice pages when practices are off", () => {
		const commands = commandList({
			...member,
			activeWorkspace: { workspaceSlug: "acme", practicesEnabled: false },
			showConversation: false,
		});
		expect(idsIn(commands, "You")).toStrictEqual(["activity"]);
		expect(idsIn(commands, "Workspace")).toStrictEqual(["workspace-activity", "teams"]);
	});

	it("switches only to another workspace", () => {
		const commands = commandList(member);
		expect(idsIn(commands, "Switch workspace")).toStrictEqual(["switch-workspace:globex"]);
		expect(commands.find((command) => command.id === "switch-workspace:globex")).toMatchObject({
			label: "Globex",
			action: { type: "switch-workspace", workspace: globex },
		});
	});

	it("returns from Your AI choice to the page that the reader left", () => {
		expect(linkOf(commandList(member), "ai-choice")).toStrictEqual({
			to: "/w/$workspaceSlug/onboarding",
			params: { workspaceSlug: "acme" },
			search: { returnTo: "/w/acme/teams" },
		});
	});

	it("gives every command its own id", () => {
		const ids = commandList({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true }).map(
			(command) => command.id,
		);
		expect(new Set(ids).size).toBe(ids.length);
	});
});
