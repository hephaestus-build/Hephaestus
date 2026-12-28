import { describe, expect, it } from "vitest";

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
	returnTo: "/w/acme/people",
};

const ADMIN = [
	"workspace-overview",
	"practice-reviews",
	"all-reviews",
	"review-observations",
	"review-problems",
	"review-settings",
	"sent-feedback",
	"mentoring-plans",
	"integrations",
	"workspace-ai-models",
	"workspace-ai-usage",
	"workspace-settings",
	"member-onboarding",
	"workspace-security",
	"workspace-audit-log",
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
		expect(idsIn(commands, "Workspace")).toStrictEqual([
			"ask-hephaestus",
			"activity",
			"workspace-activity",
			"my-reviews",
			"practice-profile",
			"practices-across-the-workspace",
			"teams",
		]);
		expect(idsIn(commands, "Admin")).toStrictEqual([]);
		expect(idsIn(commands, "Instance administration")).toStrictEqual([]);
		expect(idsIn(commands, "Your account")).toStrictEqual([
			"user-settings",
			"personal-goal",
			"your-mentoring-plans",
			"feedback-history",
			"ai-choice",
		]);
		expect([...idsIn(commands, "Actions"), ...idsIn(commands, "Change theme")]).toStrictEqual(
			EVERYONE,
		);
		expect(linkOf(commands, "activity")).toStrictEqual({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug: "acme" },
			search: { view: "yours" },
		});
	});

	it("adds the pages for an admin", () => {
		const commands = commandList({ ...member, isAdmin: true });
		expect(idsIn(commands, "Admin")).toStrictEqual(ADMIN);
		expect(idsIn(commands, "Workspace")).toStrictEqual(
			expect.arrayContaining(["practice-setup", "create-practice", "members", "team-setup"]),
		);
		expect(linkOf(commands, "workspace-overview")).toStrictEqual({
			to: "/w/$workspaceSlug/overview",
			params: { workspaceSlug: "acme" },
		});
		expect(linkOf(commands, "create-practice")).toStrictEqual({
			to: "/w/$workspaceSlug/admin/practices",
			params: { workspaceSlug: "acme" },
			search: { detail: ["practice-new:draft"] },
		});
	});

	it("opens member onboarding inside workspace settings", () => {
		const commands = commandList({ ...member, isAdmin: true });
		expect(linkOf(commands, "member-onboarding")).toStrictEqual({
			to: "/w/$workspaceSlug/settings",
			params: { workspaceSlug: "acme" },
			hash: "first-visit",
		});
	});

	it("adds the instance administration for an instance admin, keeping the workspace in view", () => {
		const commands = commandList({ ...member, isAppAdmin: true });
		expect(idsIn(commands, "Admin")).toStrictEqual([]);
		expect(idsIn(commands, "Instance administration")).toStrictEqual([
			"instance-administration",
			"instance-workspaces",
			"workspace-service-access",
			"users",
			"person-data",
			"practice-catalog",
			"reports",
			"feedback-destinations",
			"instance-settings",
			"login-providers",
			"instance-ai-models",
			"instance-ai-usage",
			"instance-audit-log",
		]);
		expect(linkOf(commands, "users")).toStrictEqual({
			to: "/admin/people",
			search: { chromeWorkspace: "acme" },
		});
	});

	it("shows Research only when the server has research available", () => {
		const commands = commandList({ ...member, isAppAdmin: true, showResearch: true });
		expect(linkOf(commands, "research-datasets")).toMatchObject({ to: "/admin/research" });
	});

	it("offers account pages and actions without a workspace", () => {
		const commands = commandList({
			...member,
			workspaces: [],
			activeWorkspace: undefined,
			// The workspace roles are false without a workspace; these prove that the list does not read them.
			isAdmin: true,
			isOwner: true,
		});
		expect(commands.map((command) => command.id)).toStrictEqual([
			"user-settings",
			"personal-goal",
			"feedback-history",
			...EVERYONE,
		]);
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
		expect(idsIn(commands, "Workspace")).toStrictEqual([
			"activity",
			"workspace-activity",
			"my-reviews",
			"teams",
		]);
	});

	/** What a page was called until the sidebar got one entry per topic. People still type it. */
	const EARLIER_NAMES: [id: string, name: string][] = [
		["practice-profile", "Practice profile"],
		["activity", "Your activity"],
		["workspace-activity", "Workspace activity"],
		["my-reviews", "My reviews"],
		["practices-across-the-workspace", "Workspace practices"],
		["teams", "Teams"],
		["feedback-history", "Feedback you sent"],
		["user-settings", "User settings"],
		["practice-reviews", "Practice reviews"],
		["review-settings", "Review settings"],
		["mentoring-plans", "Manage mentoring plans"],
		["workspace-settings", "Workspace settings"],
		["workspace-ai-usage", "AI usage"],
		["users", "Users"],
		["person-data", "Person data"],
		["research-datasets", "Research datasets"],
		["login-providers", "Sign-in providers"],
		["workspace-service-access", "Provider resource cleanup"],
		["instance-settings", "Instance settings"],
		["instance-ai-usage", "AI usage"],
	];

	it.each(EARLIER_NAMES)("finds %s by its earlier name %s", (id, name) => {
		const commands = commandList({
			...member,
			isAdmin: true,
			isOwner: true,
			isAppAdmin: true,
			showResearch: true,
		});
		const found = commands
			.filter(({ label, keywords }) =>
				[label, ...keywords].some((word) => word.toLowerCase() === name.toLowerCase()),
			)
			.map((command) => command.id);
		expect(found).toContain(id);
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
			search: { returnTo: "/w/acme/people" },
		});
	});

	it("gives every command its own id", () => {
		const ids = commandList({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true }).map(
			(command) => command.id,
		);
		expect(new Set(ids).size).toBe(ids.length);
	});

	it("goes to the pages that members can open with G and a stable letter", () => {
		const sequences = commandList({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true })
			.filter((command) => command.shortcut?.keys.length === 2)
			.map((command) => [command.id, command.shortcut?.keys.join(" ")]);
		// People learn these letters: changing one is a breaking change for them.
		expect(sequences).toStrictEqual([
			["ask-hephaestus", "g h"],
			["activity", "g a"],
			["workspace-activity", "g w"],
			["practice-profile", "g p"],
			["teams", "g t"],
			["user-settings", "g s"],
			["your-mentoring-plans", "g m"],
		]);
	});

	it("gives no sequence to a page that the role does not see", () => {
		const commands = commandList({
			...member,
			activeWorkspace: { workspaceSlug: "acme", practicesEnabled: false },
			showConversation: false,
		});
		const ids = commands.filter((command) => command.shortcut).map((command) => command.id);
		expect(ids).not.toContain("practice-profile");
		expect(ids).not.toContain("ask-hephaestus");
	});
});

describe("shortcutSheet", () => {
	it("groups shortcuts by where and how they work", () => {
		const commands = commandList(member);
		const destinations = commands
			.filter((command) => command.shortcut?.keys.length === 2)
			.map(({ id }) => id);
		const sheet = shortcutSheet(commands).map(({ heading, entries }) => [
			heading,
			entries.map((entry) => entry.id),
		]);
		expect(sheet).toStrictEqual([
			["General", ["search", "toggle-sidebar", "send-product-feedback"]],
			["Writing", ["send-message", "send"]],
			["Navigation", [...destinations, "keyboard-shortcuts"]],
		]);
	});

	it("omits the composer shortcut when conversation is unavailable", () => {
		expect(sheetIds({ ...member, showConversation: false })).not.toContain("send-message");
	});

	it("gives an admin no more shortcuts than a member", () => {
		expect(sheetIds({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true })).toStrictEqual(
			sheetIds(member),
		);
	});
});
