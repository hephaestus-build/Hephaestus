import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { exampleReference } from "@/stories/integrations/test-data";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

import { withSidebarFrame } from "./sidebar-story-frame";
import { WorkspaceSwitcher } from "./WorkspaceSwitcher";

const featureFlags = {
	practicesEnabled: true,
	publishesPublicActivity: false,
	onlyOwner: false,
	linkHosts: [] as string[],
} as const;

const meta = preview.meta({
	component: WorkspaceSwitcher,
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Switch workspaces or return to the current workspace from an account page. In the menu, a second line shows the provider login when it differs from the name.",
			},
		},
	},
	args: {
		Account: ({ provider, name, className }) => (
			<span className={className}>
				{provider !== undefined &&
					exampleReference({ provider, kind: "tool", id: "1" }).origin.name}{" "}
				{name}
			</span>
		),
		workspaces: [
			{
				displayName: "AET",
				accountLogin: "aet-org",
				workspaceSlug: "aet",
				workspaceAddress: "https://hephaestus.build/w/aet",
				id: 1,
				status: "ACTIVE",
				sites: [],
				workSources: [],
				activitySources: [],
				createdAt: new Date("2025-01-15T00:00:00Z"),
				...featureFlags,
			},
		],
		activeWorkspace: {
			displayName: "AET",
			accountLogin: "aet-org",
			workspaceSlug: "aet",
			workspaceAddress: "https://hephaestus.build/w/aet",
			id: 1,
			status: "ACTIVE",
			sites: [],
			workSources: [],
			activitySources: [],
			createdAt: new Date("2025-01-15T00:00:00Z"),
			...featureFlags,
		},
		onWorkspaceChange: fn(),
		onAddWorkspace: fn(),
	},
	decorators: [withSidebarFrame],
});

export const SingleWorkspace = meta.story();

/**
 * A workspace named the same as its account says the name once, on the button and in the menu. The
 * avatar repeats what the words already say, so it adds nothing to either name.
 */
export const SameNameAndLogin = meta.story({
	args: {
		activeWorkspace: {
			...meta.input.args.activeWorkspace,
			displayName: "HephaestusTest",
			accountLogin: "HephaestusTest",
		},
		workspaces: [
			{
				...meta.input.args.activeWorkspace,
				displayName: "HephaestusTest",
				accountLogin: "HephaestusTest",
			},
		],
	},
	play: async ({ args, canvas }) => {
		const trigger = canvas.getByRole("button", { name: "HephaestusTest" });
		await expect(within(trigger).getAllByText("HephaestusTest")).toHaveLength(1);

		await userEvent.click(trigger);
		const menu = within(await screen.findByRole("menu"));
		const item = within(menu.getByRole("group", { name: "Workspaces" })).getByRole("menuitem", {
			name: "HephaestusTest",
		});
		await expectSettledVisible(item);
		await expect(within(item).getAllByText("HephaestusTest")).toHaveLength(1);
		await expect(item).toHaveAccessibleDescription("Current workspace");
		await userEvent.click(item);
		await expect(args.onWorkspaceChange).toHaveBeenCalledWith(args.activeWorkspace);
	},
});

/** An account whose login differs only in case is still a different word, so the menu shows both. */
export const LoginDiffersOnlyInCase = meta.story({
	args: {
		activeWorkspace: {
			...meta.input.args.activeWorkspace,
			displayName: "HephaestusTest",
			accountLogin: "hephaestustest",
		},
		workspaces: [
			{
				...meta.input.args.activeWorkspace,
				displayName: "HephaestusTest",
				accountLogin: "hephaestustest",
			},
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "HephaestusTest" }));
		const menu = within(await screen.findByRole("menu"));
		await expectSettledVisible(
			menu.getByRole("menuitem", { name: "HephaestusTest hephaestustest" }),
		);
	},
});

const longName = "Software Engineering Education Research Group, Practice Review Pilot";

/** A name wraps rather than ending in an ellipsis, since it is the only place the reader sees it. */
export const LongWorkspaceName = meta.story({
	args: {
		activeWorkspace: { ...meta.input.args.activeWorkspace, displayName: longName },
		workspaces: [{ ...meta.input.args.activeWorkspace, displayName: longName }],
	},
	play: async ({ canvas }) => {
		const name = canvas.getByText(longName);
		await expect(name.scrollWidth).toBeLessThanOrEqual(name.clientWidth);
	},
});

export const WithoutAddWorkspace = meta.story({
	args: { onAddWorkspace: undefined },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /AET/u }));
		const menu = within(await screen.findByRole("menu"));
		await expectSettledVisible(menu.getByRole("menuitem", { name: /AET/u }));
		await expect(
			menu.queryByRole("menuitem", { name: "Create workspace" }),
		).not.toBeInTheDocument();
	},
});

export const MultipleWorkspaces = meta.story({
	args: {
		workspaces: [
			{
				displayName: "AET",
				accountLogin: "aet-org",
				workspaceSlug: "aet",
				workspaceAddress: "https://hephaestus.build/w/aet",
				id: 1,
				status: "ACTIVE",
				sites: [exampleReference({ provider: "GITHUB", kind: "tool", id: "1" })],
				workSources: [],
				activitySources: [],
				createdAt: new Date("2025-01-15T00:00:00Z"),
				...featureFlags,
			},
			{
				displayName: "Personal",
				accountLogin: "personal",
				workspaceSlug: "personal",
				workspaceAddress: "https://hephaestus.build/w/personal",
				id: 2,
				status: "ACTIVE",
				sites: [exampleReference({ provider: "GITLAB", kind: "tool", id: "2" })],
				workSources: [],
				activitySources: [],
				createdAt: new Date("2025-01-15T00:00:00Z"),
				...featureFlags,
			},
			{
				displayName: "Team B",
				accountLogin: "team-b",
				workspaceSlug: "team-b",
				workspaceAddress: "https://hephaestus.build/w/team-b",
				id: 3,
				status: "ACTIVE",
				sites: [
					exampleReference({ provider: "GITHUB", kind: "tool", id: "3" }),
					exampleReference({ provider: "GITLAB", kind: "tool", id: "4" }),
				],
				workSources: [],
				activitySources: [],
				createdAt: new Date("2025-01-15T00:00:00Z"),
				...featureFlags,
			},
		],
		activeWorkspace: {
			displayName: "AET",
			accountLogin: "aet-org",
			workspaceSlug: "aet",
			workspaceAddress: "https://hephaestus.build/w/aet",
			id: 1,
			status: "ACTIVE",
			sites: [exampleReference({ provider: "GITHUB", kind: "tool", id: "1" })],
			workSources: [],
			activitySources: [],
			createdAt: new Date("2025-01-15T00:00:00Z"),
			...featureFlags,
		},
	},
	play: async ({ args, canvas }) => {
		// A login that differs from the name tells two workspaces apart, so the menu shows it.
		await userEvent.click(canvas.getByRole("button", { name: "AET" }));
		const menu = within(await screen.findByRole("menu"));
		const current = menu.getByRole("menuitem", { name: "AET GitHub aet-org" });
		await expectSettledVisible(current);
		await expect(current).toHaveAccessibleDescription("Current workspace");

		await expect(menu.getByRole("menuitem", { name: "Team B team-b" })).toBeVisible();

		await expect(menu.getByRole("menuitem", { name: "Personal GitLab personal" })).toBeVisible();
		await userEvent.keyboard("{Home}{ArrowDown}{Enter}");
		await waitFor(async () => expect(screen.queryByRole("menu")).toBeNull());
		await expect(canvas.getByRole("button", { name: "AET" })).toHaveFocus();
		await expect(args.onWorkspaceChange).toHaveBeenCalledWith(
			expect.objectContaining({ workspaceSlug: "personal" }),
		);
	},
});

/** On a phone, a long name wraps on the button, and the menu opens inside the screen with the long login. */
export const PhoneLongNames = meta.story({
	args: {
		activeWorkspace: {
			...meta.input.args.activeWorkspace,
			displayName: longName,
			accountLogin: "an-organisation-with-a-very-long-account-login-and-no-spaces",
		},
		workspaces: [
			{
				...meta.input.args.activeWorkspace,
				displayName: longName,
				accountLogin: "an-organisation-with-a-very-long-account-login-and-no-spaces",
			},
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(window.innerWidth).toBe(320);
		const trigger = canvas.getByRole("button", { name: longName });
		await expectNoPageOverflow();
		await userEvent.click(trigger);
		const item = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: new RegExp(`^${longName}`, "u"),
		});
		await expectSettledVisible(item);
		await expectWithinViewport(item);
	},
});

/** A suspended workspace stays in the list and says so. */
export const Suspended = meta.story({
	args: {
		workspaces: [
			meta.input.args.activeWorkspace,
			{
				...meta.input.args.activeWorkspace,
				id: 99,
				workspaceSlug: "tidal",
				displayName: "Tidal Works",
				accountLogin: "tidal-works",
				status: "SUSPENDED",
			},
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button"));
		const item = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: /^Tidal Works.*Suspended/u,
		});
		await expectSettledVisible(item);
	},
});

export const NoWorkspacesRegular = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
		onAddWorkspace: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("No workspace");
	},
});

export const NoWorkspacesAppAdmin = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Create workspace" })).toBeEnabled();
	},
});

export const Loading = meta.story({
	args: {
		workspaces: [],
		activeWorkspace: undefined,
		loading: true,
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading workspaces")).toHaveAttribute("role", "status");
	},
});
