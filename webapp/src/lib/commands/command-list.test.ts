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
};

const ADMIN = [
	"practice-reviews",
	"all-reviews",
	"review-checks",
	"review-problems",
	"sent-feedback",
	"review-settings",
	"runs",
	"workflows",
	"integrations",
	"workspace-ai-models",
	"workspace-ai-usage",
	"workspace-settings",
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
			"your-feedback",
			"personal-goal",
			"your-mentoring-plans",
			"activity",
			"workspace-activity",
			"my-reviews",
			"practice-profile",
			"practices-across-the-workspace",
			"teams",
		]);
		expect(idsIn(commands, "Admin")).toStrictEqual([]);
		expect(idsIn(commands, "Instance administration")).toStrictEqual([]);
		// In a workspace, the goals and the plans are tabs of Mentoring.
		expect(idsIn(commands, "Your account")).toStrictEqual([
			"user-settings",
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

	it("adds the pages for an admin, without the owner's page", () => {
		const commands = commandList({ ...member, isAdmin: true });
		expect(idsIn(commands, "Admin")).toStrictEqual(ADMIN);
		expect(idsIn(commands, "Workspace")).toStrictEqual(
			expect.arrayContaining(["mentoring-plans", "practice-setup", "create-practice", "members"]),
		);
		expect(linkOf(commands, "practice-reviews")).toStrictEqual({
			to: "/w/$workspaceSlug/admin/practices/reviews/overview",
			params: { workspaceSlug: "acme" },
		});
		expect(linkOf(commands, "create-practice")).toStrictEqual({
			to: "/w/$workspaceSlug/admin/practices",
			params: { workspaceSlug: "acme" },
			search: { detail: ["practice-new:draft"] },
		});
	});

	it.each(["GitHub", "GitLab", "Slack", "Outline"])(
		"finds connection and account settings by %s",
		(name) => {
			const commands = commandList({ ...member, isAdmin: true });
			for (const id of ["integrations", "user-settings"]) {
				expect(commands.find((command) => command.id === id)?.keywords).toContain(name);
			}
		},
	);

	it("finds board reviews in Integrations and the linked account in personal settings", () => {
		const commands = commandList({ ...member, isAdmin: true });
		const terms = (id: string) => commands.find((command) => command.id === id)?.keywords;
		expect(terms("integrations")).toStrictEqual(expect.arrayContaining(["Figma", "FigJam"]));
		expect(terms("workspace-settings")).not.toContain("Figma");
		expect(terms("user-settings")).toContain("Figma");
	});

	it("adds member onboarding for the owner", () => {
		const commands = commandList({ ...member, isAdmin: true, isOwner: true });
		expect(idsIn(commands, "Admin")).toStrictEqual([
			...ADMIN.slice(0, -1),
			"member-onboarding",
			...ADMIN.slice(-1),
		]);
	});

	it("adds the instance administration for an instance admin, keeping the workspace in view", () => {
		const commands = commandList({ ...member, isAppAdmin: true });
		expect(idsIn(commands, "Admin")).toStrictEqual([]);
		expect(idsIn(commands, "Instance administration")).toStrictEqual([
			"instance-administration",
			"github-installations",
			"instance-failed-events",
			"practice-catalog",
			"instance-ai-models",
			"instance-ai-usage",
			"reports",
			"research-datasets",
			"instance-settings",
			"provider-resource-cleanup",
		]);
		expect(linkOf(commands, "github-installations")).toStrictEqual({
			to: "/admin/github-installations",
			search: { chromeWorkspace: "acme" },
		});
		expect(idsIn(commands, "Organization administration")).toStrictEqual([]);
	});
	it("separates organization administration from installation settings", () => {
		const commands = commandList({ ...member, isOrganizationAdmin: true });
		expect(idsIn(commands, "Instance administration")).toStrictEqual([]);
		expect(idsIn(commands, "Organization administration")).toStrictEqual([
			"users",
			"person-data",
			"instance-workspaces",
			"login-providers",
			"organization-apps",
			"organization-personal-ai",
			"instance-audit-log",
		]);
		expect(linkOf(commands, "users")).toStrictEqual({
			to: "/admin/users",
			search: { chromeWorkspace: "acme" },
		});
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
			"ai-choice",
			...EVERYONE.slice(0, 3),
			"user-guide",
			"admin-guide",
			"whats-new",
			"privacy",
			"imprint",
			"accessibility",
			"about",
			...EVERYONE.slice(3),
		]);
	});

	it("leaves out the practice pages when practices are off", () => {
		const commands = commandList({
			...member,
			activeWorkspace: { workspaceSlug: "acme", practicesEnabled: false },
			showConversation: false,
		});
		expect(idsIn(commands, "Workspace")).toStrictEqual([
			"personal-goal",
			"your-mentoring-plans",
			"activity",
			"workspace-activity",
			"my-reviews",
			"teams",
		]);
	});

	/** Earlier page names and tool-specific terms that people use in Search. */
	const SEARCH_TERMS: [id: string, name: string][] = [
		["practice-profile", "Practice profile"],
		["activity", "Your activity"],
		["workspace-activity", "Workspace activity"],
		["my-reviews", "My reviews"],
		["practices-across-the-workspace", "Workspace practices"],
		["teams", "Teams"],
		["teams", "Groups"],
		["teams", "Directory"],
		["workspace-activity", "Group activity"],
		["feedback-history", "Feedback you sent"],
		["user-settings", "User settings"],
		["all-reviews", "Practice reviews"],
		["practice-reviews", "Review overview"],
		["ask-hephaestus", "Ask Hephaestus"],
		["your-feedback", "Your feedback"],
		["review-settings", "Review settings"],
		["mentoring-plans", "Manage mentoring plans"],
		["workspace-settings", "Workspace settings"],
		["workspace-ai-usage", "AI usage"],
		["users", "Users"],
		["person-data", "Person data"],
		["research-datasets", "Research datasets"],
		["login-providers", "Sign-in providers"],
		["provider-resource-cleanup", "Provider resource cleanup"],
		["instance-settings", "Instance settings"],
		["instance-ai-usage", "AI usage"],
	];

	it.each(SEARCH_TERMS)("finds %s by the search term %s", (id, name) => {
		const commands = commandList({
			...member,
			isAdmin: true,
			isOwner: true,
			isAppAdmin: true,
			isOrganizationAdmin: true,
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

	it("opens the settings over the page that the reader is on", () => {
		const commands = commandList(member);
		expect(linkOf(commands, "user-settings")).toMatchObject({
			to: ".",
			mask: { to: "/settings" },
		});
		expect(linkOf(commands, "ai-choice")).toMatchObject({
			to: ".",
			mask: { to: "/settings/$section", params: { section: "ai" }, hash: "ai-choice" },
		});
	});

	it("finds Help, the legal pages and the version by the words that people use", () => {
		const commands = commandList(member);
		const found = (word: string) =>
			commands
				.filter(({ label, keywords }) =>
					[label, ...keywords].some((each) => each.toLowerCase() === word),
				)
				.map((command) => command.id);
		expect(found("imprint")).toStrictEqual(["imprint"]);
		expect(found("bug")).toStrictEqual(["send-product-feedback"]);
		expect(found("docs")).toStrictEqual(["user-guide"]);
		expect(found("version")).toStrictEqual(["whats-new", "about"]);
	});

	it("gives every command its own id", () => {
		const ids = commandList({
			...member,
			isAdmin: true,
			isOwner: true,
			isAppAdmin: true,
			isOrganizationAdmin: true,
		}).map((command) => command.id);
		expect(new Set(ids).size).toBe(ids.length);
	});

	it("goes to the pages that members can open with G and a stable letter", () => {
		const sequences = commandList({
			...member,
			isAdmin: true,
			isOwner: true,
			isAppAdmin: true,
			isOrganizationAdmin: true,
		})
			.filter((command) => command.shortcut?.keys.length === 2)
			.map((command) => [command.id, command.shortcut?.keys.join(" ")]);
		// People learn these letters: changing one is a breaking change for them.
		expect(sequences).toStrictEqual([
			["ask-hephaestus", "g h"],
			["your-mentoring-plans", "g m"],
			["activity", "g a"],
			["workspace-activity", "g w"],
			["practice-profile", "g p"],
			["teams", "g t"],
			["user-settings", "g s"],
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
		expect(
			sheetIds({
				...member,
				isAdmin: true,
				isOwner: true,
				isAppAdmin: true,
				isOrganizationAdmin: true,
			}),
		).toStrictEqual(sheetIds(member));
	});
});
