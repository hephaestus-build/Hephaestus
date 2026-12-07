import { describe, expect, it } from "vitest";

import { ATTACHABLE_PAGES, isAttachablePage } from "@/lib/page-tools/attachable-pages";

import { type Command, type CommandListInputs, commandList } from "./command-list";
import { shortcutSheet } from "./shortcut-sheet";

const acme = { displayName: "Acme", workspaceSlug: "acme" };
const globex = { displayName: "Globex", workspaceSlug: "globex" };

const member: CommandListInputs = {
	workspaces: [acme, globex],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: false,
	isOwner: false,
	isAppAdmin: false,
	showConversation: true,
	showPersonalConversation: false,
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
	"keyboard-shortcuts",
	"theme-light",
	"theme-dark",
	"theme-system",
];

function idsIn(commands: Command[], group: Command["group"]): string[] {
	return commands.filter((command) => command.group === group).map((command) => command.id);
}

function sheetIds(inputs: CommandListInputs): string[] {
	return shortcutSheet(commandList(inputs)).flatMap(({ entries }) =>
		entries.map((entry) => entry.id),
	);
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

	it("offers the person's own Ask Hephaestus without a workspace, where the account offers it", () => {
		const commands = commandList({
			...member,
			workspaces: [],
			activeWorkspace: undefined,
			showPersonalConversation: true,
		});
		expect(idsIn(commands, "You")).toStrictEqual(["ask-hephaestus"]);
		expect(linkOf(commands, "ask-hephaestus")).toStrictEqual({
			to: "/ask",
			search: { chromeWorkspace: undefined },
		});
	});

	it("keeps the workspace conversation as Ask Hephaestus inside a workspace", () => {
		const commands = commandList({ ...member, showPersonalConversation: true });
		expect(commands.filter(({ id }) => id === "ask-hephaestus")).toHaveLength(1);
		expect(linkOf(commands, "ask-hephaestus")).toMatchObject({
			to: "/w/$workspaceSlug/conversation",
		});
	});

	it("leaves out the practice pages when practices are off", () => {
		const commands = commandList({
			...member,
			activeWorkspace: { workspaceSlug: "acme", practicesEnabled: false },
			showConversation: false,
			showPersonalConversation: false,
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

	it("goes to the pages that every member's sidebar offers with G and a stable letter", () => {
		const sequences = commandList({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true })
			.filter((command) => command.shortcut?.keys.length === 2)
			.map((command) => [command.id, command.shortcut?.keys.join(" ")]);
		// People learn these letters: changing one is a breaking change for them.
		expect(sequences).toStrictEqual([
			["practice-profile", "g p"],
			["activity", "g a"],
			["ask-hephaestus", "g h"],
			["workspace-activity", "g w"],
			["teams", "g t"],
			["user-settings", "g s"],
		]);
	});

	it("gives no sequence to a page that the role does not see", () => {
		const commands = commandList({
			...member,
			activeWorkspace: { workspaceSlug: "acme", practicesEnabled: false },
			showConversation: false,
			showPersonalConversation: false,
		});
		const ids = commands.filter((command) => command.shortcut).map((command) => command.id);
		expect(ids).not.toContain("practice-profile");
		expect(ids).not.toContain("ask-hephaestus");
	});
});

/** A page's route id, from its link: the signed-in layout's id before the path, without an index's slash. */
function routeIdOf(command: Extract<Command, { kind: "page" }>): string {
	return `/_authenticated${String(command.link.to)}`.replace(/\/$/u, "");
}

describe("attachable pages", () => {
	const everything = commandList({
		...member,
		isAdmin: true,
		isOwner: true,
		isAppAdmin: true,
	});
	const attachable = Object.keys(ATTACHABLE_PAGES).map((id) => id.replace(/\/$/u, ""));
	// Every page under a heading that holds other people's work: the workspace and administration.
	const others = everything.filter(
		(command): command is Extract<Command, { kind: "page" }> =>
			command.kind === "page" && command.group !== "You" && command.group !== "Settings",
	);

	it("hold no administration, team or workspace page", () => {
		for (const id of attachable) {
			expect(id).not.toMatch(
				/\/admin(?:\/|$)|\/teams(?:\/|$)|workspace-activity|practices-across/u,
			);
		}
		expect(others.length).toBeGreaterThan(20);
		for (const command of others) {
			expect(attachable, `${command.label} shows other people's work`).not.toContain(
				routeIdOf(command),
			);
		}
	});

	it("are only the pages declared, so a new page is not attachable", () => {
		expect(isAttachablePage("/_authenticated/w/$workspaceSlug/practice-profile")).toBe(true);
		expect(isAttachablePage("/_authenticated/settings")).toBe(false);
		expect(isAttachablePage("/_authenticated/w/$workspaceSlug/activity")).toBe(false);
		expect(isAttachablePage("/_authenticated/w/$workspaceSlug/conversation")).toBe(false);
		expect(isAttachablePage("toString")).toBe(false);
		expect(isAttachablePage(undefined)).toBe(false);
	});

	it("say why each one shows only the reader's own content", () => {
		for (const reason of Object.values(ATTACHABLE_PAGES)) {
			expect(reason).toMatch(/reader's own/u);
		}
	});
});

describe("shortcutSheet", () => {
	it("lists the shortcuts under the palette's headings, with search and send beside them", () => {
		const sheet = shortcutSheet(commandList(member)).map(({ heading, entries }) => [
			heading,
			entries.map((entry) => entry.id),
		]);
		expect(sheet).toStrictEqual([
			["You", ["practice-profile", "activity", "ask-hephaestus"]],
			["Workspace", ["workspace-activity", "teams"]],
			["Settings", ["user-settings"]],
			["Actions", ["search", "toggle-sidebar", "send-product-feedback", "keyboard-shortcuts"]],
			["While you write", ["send"]],
		]);
	});

	it("gives an admin no more shortcuts than a member", () => {
		expect(sheetIds({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true })).toStrictEqual(
			sheetIds(member),
		);
	});
});
