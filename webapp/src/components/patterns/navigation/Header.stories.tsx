import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { CommandPaletteButton } from "@/components/patterns/navigation/command-palette/CommandPaletteButton";
import { SidebarProvider, SidebarTrigger } from "@/components/ui/sidebar";
import { feedbackButton } from "@/stories/header-actions";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import Header from "./Header";

const meta = preview.meta({
	component: Header,
	parameters: {
		layout: "fullscreen",
	},
	globals: { viewport: { value: "desktop" } },
	argTypes: {
		commandPalette: { control: false },
		feedbackDialog: { control: false },
		sidebarTrigger: { control: false },
	},
	args: {
		version: "1.0.0",
		environmentName: "Production",
		isProduction: true,
		name: "John Doe",
		username: "johnDoe",
		workspaceSlug: "demo-workspace",
		sidebarTrigger: <SidebarTrigger />,
		commandPalette: <CommandPaletteButton onOpen={fn()} />,
		feedbackDialog: feedbackButton,
		onLogin: fn(),
		onLogout: fn(),
		onRetrySession: fn(),
		sessionRetryPending: false,
	},
	decorators: [
		(Story) => (
			<SidebarProvider className="min-h-0">
				<div className="w-full">
					<Story />
				</div>
			</SidebarProvider>
		),
	],
});

export const Default = meta.story({
	args: {
		session: "signed-in",
	},
});

export const Staging = meta.story({
	args: {
		session: "signed-in",
		environmentName: "Staging",
		isProduction: false,
	},
});

export const Development = meta.story({
	args: {
		session: "signed-in",
		version: "DEV",
		environmentName: "Local",
		isProduction: false,
	},
});

export const LoggedOut = meta.story({
	args: {
		session: "signed-out",
	},
});

/** The public example can open without checking who is signed in. */
export const SessionUnchecked = meta.story({
	args: { session: "unchecked", sidebarTrigger: undefined, workspaceSlug: undefined },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open your workspace" })).toHaveAttribute(
			"href",
			"/login",
		);
		await expect(canvas.queryByRole("button", { name: "Sign in" })).toBeNull();
		await expectNoPageOverflow();
	},
});

/** The server cannot say who is signed in, as during a restart: no sign-in is offered. */
export const Unavailable = meta.story({
	args: {
		session: "unavailable",
		sidebarTrigger: undefined,
	},
	play: async ({ args, canvas }) => {
		canvas.getByText("Hephaestus is not reachable right now");
		await expect(canvas.queryByRole("button", { name: "Sign in" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect" }));
		await expect(args.onRetrySession).toHaveBeenCalledOnce();
	},
});

/** The message and its retry fit beside the controls on the narrowest screen. */
export const UnavailableMobile = meta.story({
	args: {
		session: "unavailable",
		sidebarTrigger: undefined,
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText("Not reachable")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Reconnect" })).toBeVisible();
	},
});

export const SessionRetryPending = meta.story({
	args: {
		session: "unavailable",
		sessionRetryPending: true,
		sidebarTrigger: undefined,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas }) => {
		await expectNoPageOverflow();
		const retry = canvas.getByRole("button", { name: "Reconnecting…" });
		await expect(retry).toHaveAttribute("aria-disabled", "true");
		retry.focus();
		await expect(retry).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onRetrySession).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: {
		session: "loading",
	},
});

export const NoWorkspace = meta.story({
	args: {
		session: "signed-in",
		workspaceSlug: undefined,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Account/u }));
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.queryByRole("menuitem", { name: "Mentoring plans" })).toBeNull();
		await expect(menu.getByRole("menuitem", { name: "Personal goal" })).toHaveAttribute(
			"href",
			"/our-work",
		);
		await userEvent.keyboard("{Escape}");
	},
});

/** The personal goal belongs to the account. Mentoring plans belong to the selected workspace. */
export const AccountMenu = meta.story({
	args: {
		session: "signed-in",
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Send feedback about Hephaestus" }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Account/u }));
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.getByRole("menuitem", { name: "Mentoring plans" })).toHaveAttribute(
			"href",
			"/w/demo-workspace/mentoring-plans",
		);
		const settings = menu.getByRole("menuitem", { name: "Your settings" });
		await expectSettledVisible(settings);
		await expect(settings).toHaveAttribute("href", "/settings?chromeWorkspace=demo-workspace");
		await expect(menu.getByRole("menuitem", { name: "Personal goal" })).toHaveAttribute(
			"href",
			"/our-work?chromeWorkspace=demo-workspace",
		);
		await expect(menu.getByRole("menuitem", { name: "Product feedback you sent" })).toHaveAttribute(
			"href",
			"/product-feedback?chromeWorkspace=demo-workspace",
		);
		await expect(menu.getAllByRole("menuitem").map((item) => item.textContent)).toEqual([
			"Your settings",
			"Personal goal",
			"Mentoring plans",
			"Product feedback you sent",
			"Theme",
			"Sign out",
		]);
		// Escape gives focus back to the button that opened the menu.
		const account = canvas.getByRole("button", { name: /^Account/u });
		await waitFor(async () => expect(account).not.toHaveFocus());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(account).toHaveFocus());
	},
});

/** An instance admin enters the administration here, with the number of reports that wait. */
export const AccountMenuInstanceAdmin = meta.story({
	args: { session: "signed-in", isAppAdmin: true, waitingReports: 3 },
	play: async ({ canvas }) => {
		const account = canvas.getByRole("button", { name: /^Account, .*3 reports waiting$/u });
		await expect(within(account).getByText("3", { exact: true })).toBeVisible();
		await userEvent.click(account);
		const administration = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: /Instance administration\s*, 3 reports waiting/u,
		});
		await expectSettledVisible(administration);
		await expect(administration).toHaveAttribute("href", "/admin?chromeWorkspace=demo-workspace");
	},
});

export const ThemeInMenu = meta.story({
	args: { session: "signed-in" },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Account/u }));
		await userEvent.click(within(await screen.findByRole("menu")).getByText("Theme"));
		await expectSettledVisible(await screen.findByRole("menuitemradio", { name: "Dark" }));
		await expect(screen.getAllByRole("menuitemradio", { checked: true })).toHaveLength(1);
	},
});

/**
 * Get started in the account menu: a link to the reader's Get started page in this workspace, which
 * also shows the sidebar button again after the reader hid it.
 */
export const GetStartedInMenu = meta.story({
	args: {
		session: "signed-in",
		workspaceSlug: "acme",
		showGetStarted: true,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Account/u }));
		const menu = within(await screen.findByRole("menu"));
		const getStarted = menu.getByRole("menuitem", { name: "Get started" });
		await expectSettledVisible(getStarted);
		await expect(menu.getAllByRole("menuitem").map((item) => item.textContent)).toEqual([
			"Get started",
			"Your settings",
			"Personal goal",
			"Mentoring plans",
			"Product feedback you sent",
			"Theme",
			"Sign out",
		]);
		await expect(getStarted).toHaveAttribute("href", "/w/acme/onboarding#get-started");
	},
});

/**
 * Beside the expanded sidebar, the header gets the room left over, not the window's width: at a
 * 768 px window that is 512 px. Its words follow that room, so nothing scrolls sideways.
 */
export const BesideExpandedSidebar = meta.story({
	args: {
		session: "signed-in",
	},
	decorators: [
		(Story) => (
			<div className="w-[32rem]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, canvasElement }) => {
		const header = canvasElement.querySelector("header");
		await expect(header).not.toBeNull();
		await expect(header?.scrollWidth).toBeLessThanOrEqual(header?.clientWidth ?? 0);
		await expect(canvas.getByRole("button", { name: /^Account, /u })).toBeVisible();
	},
});

/** A little more room (an 868 px window beside the sidebar) still fits, with the words of the buttons hidden. */
export const BesideExpandedSidebarWider = meta.story({
	args: {
		session: "signed-in",
	},
	decorators: [
		(Story) => (
			<div className="w-[38.25rem]">
				<Story />
			</div>
		),
	],
	play: async ({ canvasElement }) => {
		const header = canvasElement.querySelector("header");
		await expect(header?.scrollWidth).toBeLessThanOrEqual(header?.clientWidth ?? 0);
	},
});

/**
 * Beside the sidebar on a 1024 px window, the header has 768 px. Search shows its word and key, and
 * the release tag waits for more room, so the row keeps space to spare in every browser.
 */
export const BesideExpandedSidebarWide = meta.story({
	args: {
		session: "signed-in",
	},
	decorators: [
		(Story) => (
			<div className="w-[48rem]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, canvasElement }) => {
		const header = canvasElement.querySelector("header");
		await expect(header?.scrollWidth).toBeLessThanOrEqual(header?.clientWidth ?? 0);
		await expect(canvas.getByText("Search")).toBeVisible();
		await expect(canvas.getByText("Send feedback")).toBeVisible();
	},
});

/**
 * A long environment name is cut short, so the tag never pushes the header past its room. The
 * tag still carries the whole name for screen readers and in its tooltip.
 */
export const LongEnvironmentName = meta.story({
	args: {
		session: "signed-in",
		environmentName: "Staging pre-release candidate eu-central",
		isProduction: false,
	},
	decorators: [
		(Story) => (
			<div className="w-[56rem]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, canvasElement }) => {
		const header = canvasElement.querySelector("header");
		await expect(header?.scrollWidth).toBeLessThanOrEqual(header?.clientWidth ?? 0);
		const name = canvas.getByText("Staging pre-release candidate eu-central");
		await expect(name).toBeVisible();
		// A keyboard reader reaches the tag, a button named by the whole name, which opens the tooltip.
		await expect(
			canvas.getByRole("button", { name: "Staging pre-release candidate eu-central" }),
		).toContainElement(name);
	},
});

export const Mobile = meta.story({
	args: {
		session: "signed-in",
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		// Firefox lays this row out wider than Chromium does, so Chromium has to show room to spare
		// between the logo and the controls: a row that fits exactly here overflows there.
		const logo = canvas.getByRole("link", { name: "Hephaestus home" });
		const feedback = canvas.getByRole("button", { name: "Send feedback about Hephaestus" });
		await expect(canvas.queryByRole("button", { name: "Ask Hephaestus" })).toBeNull();
		await expect(
			feedback.getBoundingClientRect().left - logo.getBoundingClientRect().right,
		).toBeGreaterThanOrEqual(40);
	},
});
