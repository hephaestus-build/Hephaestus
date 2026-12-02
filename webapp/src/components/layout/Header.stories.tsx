import type { Meta, StoryObj } from "@storybook/react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";

import { CommandPaletteButton } from "@/components/command-palette/CommandPaletteButton";
import { ConversationPanel } from "@/components/conversation/ConversationPanel";
import { ProductFeedbackButton } from "@/components/product-feedback/ProductFeedbackButton";
import { SidebarProvider, SidebarTrigger } from "@/components/ui/sidebar";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import Header from "./Header";

const meta = {
	component: Header,
	parameters: {
		layout: "fullscreen",
	},
	globals: { viewport: { value: "desktop" } },
	tags: ["autodocs"],
	argTypes: {
		commandPalette: { control: false },
		feedbackDialog: { control: false },
		conversation: { control: false },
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
		feedbackDialog: <ProductFeedbackButton onSendFeedback={fn()} />,
		conversation: (
			<ConversationPanel onOpenInConversation={fn()}>
				<p className="p-4">Your conversation</p>
			</ConversationPanel>
		),
		onLogin: fn(),
		onLogout: fn(),
		onRetrySession: fn(),
	},
	decorators: [
		(Story) => (
			<SidebarProvider>
				<div className="w-full">
					<Story />
				</div>
			</SidebarProvider>
		),
	],
} satisfies Meta<typeof Header>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	args: {
		session: "signed-in",
	},
};

export const Staging: Story = {
	args: {
		session: "signed-in",
		environmentName: "Staging",
		isProduction: false,
	},
};

export const Development: Story = {
	args: {
		session: "signed-in",
		version: "DEV",
		environmentName: "Local",
		isProduction: false,
	},
};

export const LoggedOut: Story = {
	args: {
		session: "signed-out",
	},
};

/** The server cannot say who is signed in, as during a restart: no sign-in is offered. */
export const Unavailable: Story = {
	args: {
		session: "unavailable",
		sidebarTrigger: undefined,
	},
	play: async ({ args, canvas }) => {
		canvas.getByText("Hephaestus is not reachable right now");
		await expect(canvas.queryByRole("button", { name: "Sign in" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		await expect(args.onRetrySession).toHaveBeenCalledOnce();
	},
};

/** The message and its retry fit beside the controls on the narrowest screen. */
export const UnavailableMobile: Story = {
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
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
};

export const Loading: Story = {
	args: {
		session: "loading",
	},
};

export const NoWorkspace: Story = {
	args: {
		session: "signed-in",
		workspaceSlug: undefined,
	},
};

/**
 * Open, so the accessibility check sees links as menu items, which a wrapping link would break.
 * The menu holds account tasks only: Activity is in the sidebar, and each place has one name.
 */
export const AccountMenu: Story = {
	args: {
		session: "signed-in",
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Send feedback about Hephaestus" }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Account/u }));
		const menu = within(await screen.findByRole("menu"));
		const settings = menu.getByRole("menuitem", { name: "User settings" });
		await expectSettledVisible(settings);
		await expect(settings).toHaveAttribute("href", "/settings?chromeWorkspace=demo-workspace");
		await expect(menu.getByRole("menuitem", { name: "Our work" })).toHaveAttribute(
			"href",
			"/our-work?chromeWorkspace=demo-workspace",
		);
		await expect(menu.getByRole("menuitem", { name: "Your reports" })).toHaveAttribute(
			"href",
			"/product-feedback?chromeWorkspace=demo-workspace",
		);
		await expect(menu.getAllByRole("menuitem").map((item) => item.textContent)).toEqual([
			"Our work",
			"User settings",
			"Your reports",
			"Sign out",
		]);
		// Escape gives focus back to the button that opened the menu.
		const account = canvas.getByRole("button", { name: /^Account/u });
		await waitFor(async () => expect(account).not.toHaveFocus());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(account).toHaveFocus());
	},
};

/**
 * Get started, after the reader hid it or finished it: the account menu shows it in the corner again.
 * It is the first account task, so a reader who hid the list finds it where the toast said.
 */
export const GetStartedInMenu: Story = {
	args: {
		session: "signed-in",
		onShowGetStarted: fn(),
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Account/u }));
		const menu = within(await screen.findByRole("menu"));
		const getStarted = menu.getByRole("menuitem", { name: "Get started" });
		await expectSettledVisible(getStarted);
		await expect(menu.getAllByRole("menuitem").map((item) => item.textContent)).toEqual([
			"Get started",
			"Our work",
			"User settings",
			"Your reports",
			"Sign out",
		]);
		await userEvent.click(getStarted);
		await expect(args.onShowGetStarted).toHaveBeenCalledOnce();
	},
};

/**
 * Beside the expanded sidebar, the header gets the room left over, not the window's width: at a
 * 768 px window that is 512 px. Its words follow that room, so nothing scrolls sideways.
 */
export const BesideExpandedSidebar: Story = {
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
};

/** A little more room (an 868 px window beside the sidebar) still fits, with the words of the buttons hidden. */
export const BesideExpandedSidebarWider: Story = {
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
};

/**
 * Beside the sidebar on a 1024 px window, the header has 768 px. Search shows its word and key, and
 * the release tag waits for more room, so the row keeps space to spare in every browser.
 */
export const BesideExpandedSidebarWide: Story = {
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
};

/**
 * A long environment name is cut short, so the tag never pushes the header past its room. The
 * tag still carries the whole name for screen readers and in its tooltip.
 */
export const LongEnvironmentName: Story = {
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
};

export const Mobile: Story = {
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
		await expect(canvas.getByRole("button", { name: "Ask Hephaestus" })).toBeVisible();
		await expect(
			feedback.getBoundingClientRect().left - logo.getBoundingClientRect().right,
		).toBeGreaterThanOrEqual(40);
	},
};
