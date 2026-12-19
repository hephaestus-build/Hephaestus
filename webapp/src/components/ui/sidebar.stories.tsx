import { checkPattern } from "@ui-sdk/core/testing";
import { ActivityIcon, InboxIcon, SettingsIcon } from "lucide-react";
import { expect, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Sidebar,
	SidebarContent,
	SidebarGroup,
	SidebarGroupLabel,
	SidebarHeader,
	SidebarInset,
	SidebarMenu,
	SidebarMenuBadge,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarProvider,
	SidebarTrigger,
	useSidebar,
} from "@/components/ui/sidebar";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

const meta = preview.meta({
	component: Sidebar,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	args: { collapsible: "icon" },
	render: (args) => (
		<SidebarProvider dir={args.dir}>
			<Sidebar {...args}>
				<Navigation />
			</Sidebar>
			<SidebarInset>
				<main className="space-y-4 p-4">
					<SidebarTrigger />
					<h1>Workspace activity</h1>
					<Button variant="outline">Refresh activity</Button>
				</main>
			</SidebarInset>
		</SidebarProvider>
	),
});

function Navigation() {
	const { isMobile } = useSidebar();
	return (
		<>
			{isMobile && (
				<SidebarHeader>
					<SidebarTrigger aria-label="Close navigation" />
				</SidebarHeader>
			)}
			<SidebarContent>
				<SidebarGroup>
					<SidebarGroupLabel>Workspace</SidebarGroupLabel>
					<SidebarMenu aria-label="Workspace">
						<SidebarMenuItem>
							<SidebarMenuButton
								isActive
								aria-current="page"
								tooltip="Activity"
								render={<a href="#activity" />}
							>
								<ActivityIcon aria-hidden />
								<span>Activity</span>
							</SidebarMenuButton>
						</SidebarMenuItem>
						<SidebarMenuItem>
							<SidebarMenuButton tooltip="Reviews (3 unread)">
								<InboxIcon aria-hidden />
								<span>
									Reviews<span className="sr-only"> (3 unread)</span>
								</span>
							</SidebarMenuButton>
							<SidebarMenuBadge aria-hidden>3</SidebarMenuBadge>
						</SidebarMenuItem>
					</SidebarMenu>
				</SidebarGroup>
				<SidebarGroup>
					<SidebarGroupLabel>Account</SidebarGroupLabel>
					<SidebarMenu aria-label="Account">
						<SidebarMenuItem>
							<SidebarMenuButton tooltip="Settings" render={<a href="#settings" />}>
								<SettingsIcon aria-hidden />
								<span>Settings</span>
							</SidebarMenuButton>
						</SidebarMenuItem>
					</SidebarMenu>
				</SidebarGroup>
			</SidebarContent>
		</>
	);
}

export const DesktopNavigation = meta.story({
	play: async ({ canvas, userEvent }) => {
		const navigation = within(canvas.getByRole("navigation", { name: "Primary" }));
		const workspace = within(navigation.getByRole("list", { name: "Workspace" }));
		const account = within(navigation.getByRole("list", { name: "Account" }));
		const activity = workspace.getByRole("link", { name: "Activity" });
		const reviews = workspace.getByRole("button", { name: "Reviews (3 unread)" });
		const settings = account.getByRole("link", { name: "Settings" });
		const trigger = canvas.getByRole("button", { name: "Toggle sidebar" });

		await expect(activity).toHaveAttribute("data-active");
		await expect(activity).toHaveAttribute("aria-current", "page");
		await expect(activity).not.toHaveAttribute("aria-describedby");
		await expect(settings).not.toHaveAttribute("aria-current");
		await expect(workspace.getByText("3", { selector: "[data-sidebar=menu-badge]" })).toBeVisible();
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		for (const control of [activity, reviews, settings, trigger]) {
			await userEvent.tab();
			await expect(control).toHaveFocus();
		}
	},
});

export const IconOnlyNavigation = meta.story({
	play: async ({ canvas, userEvent }) => {
		const nav = canvas.getByRole("navigation", { name: "Primary" });
		const panel = nav.closest("[data-slot=sidebar]");
		const trigger = canvas.getByRole("button", { name: "Toggle sidebar" });
		const navigation = within(nav);
		const activity = navigation.getByRole("link", { name: "Activity" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(panel).toHaveAttribute("data-state", "collapsed");
		await expect(panel).toHaveAttribute("data-collapsible", "icon");
		await expect(
			navigation.getByText("3", { selector: "[data-sidebar=menu-badge]" }),
		).not.toBeVisible();

		for (const control of [
			navigation.getByRole("link", { name: "Settings" }),
			navigation.getByRole("button", { name: "Reviews (3 unread)" }),
			activity,
		]) {
			await userEvent.tab({ shift: true });
			await expect(control).toHaveFocus();
		}
		const tooltip = await screen.findByText("Activity", {
			selector: "[data-slot=tooltip-content]",
		});
		await expect(tooltip).toHaveAttribute("data-open");
		await expect(activity).toHaveAccessibleDescription("Activity");

		await userEvent.keyboard("{Control>}b{/Control}");
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expect(panel).toHaveAttribute("data-state", "expanded");
		await expect(activity).toHaveFocus();
		await expect(activity).not.toHaveAttribute("aria-describedby");
		await userEvent.keyboard("{Meta>}b{/Meta}");
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
	},
});

export const MobileNavigation = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Toggle sidebar" });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(canvas.queryByRole("navigation", { name: "Primary" })).toBeNull();
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");

		const dialog = await screen.findByRole("dialog", { name: "Navigation" });
		const sheet = within(dialog);
		const navigation = within(sheet.getByRole("navigation", { name: "Primary" }));
		const close = sheet.getByRole("button", { name: "Close navigation" });
		const settings = navigation.getByRole("link", { name: "Settings" });
		await expect(dialog).toHaveAttribute("data-mobile", "true");
		await expect(dialog).toHaveAttribute("data-open");
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await waitFor(async () => expect(close).toHaveFocus());
		await userEvent.tab({ shift: true });
		await expect(settings).toHaveFocus();
		await userEvent.tab();
		await expect(close).toHaveFocus();
		await expectWithinViewport(dialog);
		await expectNoPageOverflow();

		await checkPattern(dialog, "dialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(trigger).toHaveAttribute("aria-expanded", "false");

		// The keys that open the sheet close it again, although the open sheet holds the page's keys.
		await userEvent.keyboard("{Control>}b{/Control}");
		const reopened = await screen.findByRole("dialog", { name: "Navigation" });
		await waitFor(async () =>
			expect(within(reopened).getByRole("button", { name: "Close navigation" })).toHaveFocus(),
		);
		await userEvent.keyboard("{Control>}b{/Control}");
		await waitFor(async () => expect(trigger).toHaveAttribute("aria-expanded", "false"));
	},
});

export const RightToLeftNavigation = meta.story({
	args: { dir: "rtl", side: "right" },
	play: async ({ canvas, userEvent }) => {
		const nav = canvas.getByRole("navigation", { name: "Primary" });
		const navigation = within(nav);
		const activity = navigation.getByRole("link", { name: "Activity" });
		const reviews = navigation.getByRole("button", { name: "Reviews (3 unread)" });
		await expect(nav.closest("[data-slot=sidebar-container]")).toHaveAttribute("dir", "rtl");
		await expect(nav.getBoundingClientRect().right).toBe(window.innerWidth);
		await expect(getComputedStyle(activity).textAlign).toBe("start");
		await userEvent.tab();
		await expect(activity).toHaveFocus();
		await userEvent.tab();
		await expect(reviews).toHaveFocus();
	},
});
