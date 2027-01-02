import { checkPattern } from "@ui-sdk/core/testing";
import {
	ActivityIcon,
	InboxIcon,
	SettingsIcon,
	BoxesIcon,
	GitPullRequestIcon,
	GitMergeIcon,
} from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { SIDEBAR_SHORTCUT } from "@/app/shell/keyboard-shortcuts";

import { Button } from "@/components/ui/button";
import {
	Sidebar,
	SidebarContent,
	SidebarFooter,
	SidebarGroupContent,
	SidebarInput,
	SidebarMenuSkeleton,
	SidebarMenuSub,
	SidebarMenuSubButton,
	SidebarMenuSubItem,
	SidebarRail,
	SidebarSeparator,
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
	subcomponents: {
		SidebarContent,
		SidebarFooter,
		SidebarGroup,
		SidebarGroupContent,
		SidebarGroupLabel,
		SidebarHeader,
		SidebarInput,
		SidebarInset,
		SidebarMenu,
		SidebarMenuBadge,
		SidebarMenuButton,
		SidebarMenuItem,
		SidebarMenuSkeleton,
		SidebarMenuSub,
		SidebarMenuSubButton,
		SidebarMenuSubItem,
		SidebarProvider,
		SidebarRail,
		SidebarSeparator,
		SidebarTrigger,
	},
	parameters: { layout: "fullscreen", controls: { include: ["side", "variant", "collapsible"] } },
	argTypes: {
		side: { options: ["left", "right"], control: "inline-radio" },
		variant: { options: ["sidebar", "floating", "inset"], control: "inline-radio" },
		collapsible: { options: ["icon", "offcanvas", "none"], control: "inline-radio" },
	},
	args: { collapsible: "icon", side: "left", variant: "sidebar" },
	render: (args, { viewMode }) => (
		<SidebarProvider
			shortcut={viewMode === "story" ? SIDEBAR_SHORTCUT.keys[0] : undefined}
			dir={args.dir}
		>
			<Workspace {...args} />
		</SidebarProvider>
	),
});

const groups = {
	Workspace: [
		{ label: "Activity", icon: ActivityIcon, href: "#activity" },
		{ label: "Reviews", icon: InboxIcon, href: "#reviews" },
	],
	Account: [{ label: "Settings", icon: SettingsIcon, href: "#settings" }],
} as const;
const titles = { Activity: "Workspace activity", Reviews: "Unread reviews", Settings: "Settings" };
const changes = [
	{ title: "Keep filters when switching tabs", project: "atlas-web", number: 86, merged: false },
	{ title: "Restore the last draft", project: "mobile", number: 71, merged: true },
	{ title: "Retry interrupted uploads", project: "api", number: 45, merged: false },
];

function Workspace({
	loading = false,
	...props
}: ComponentProps<typeof Sidebar> & { loading?: boolean }) {
	const { isMobile, setOpenMobile, state } = useSidebar();
	const [current, setCurrent] = useState<keyof typeof titles>("Activity");
	const [showMerged, setShowMerged] = useState(true);
	const folded = state === "collapsed" && !isMobile;
	const settings = current === "Settings";
	const activity = current === "Activity";
	return (
		<>
			<Sidebar {...props}>
				<SidebarHeader>
					<div className="flex min-w-0 items-center gap-2">
						<span className="grid size-8 shrink-0 place-items-center rounded-lg bg-sidebar-primary text-sidebar-primary-foreground">
							<BoxesIcon aria-hidden className="size-4" />
						</span>
						{!folded && <span className="flex-1 truncate text-sm font-semibold">Atlas Studio</span>}
						{isMobile && <SidebarTrigger aria-label="Close navigation" />}
					</div>
				</SidebarHeader>
				<SidebarContent>
					{Object.entries(groups).map(([group, pages]) => (
						<SidebarGroup key={group}>
							<SidebarGroupLabel>{group}</SidebarGroupLabel>
							<SidebarMenu aria-label={group} aria-busy={loading}>
								{loading
									? pages.map(({ label }) => (
											<SidebarMenuItem key={label}>
												<SidebarMenuSkeleton showIcon />
											</SidebarMenuItem>
										))
									: pages.map(({ label, icon: Icon, href }) => (
											<SidebarMenuItem key={label}>
												<SidebarMenuButton
													isActive={current === label}
													tooltip={label === "Reviews" ? "Reviews (3 unread)" : label}
													render={<a href={href} />}
													onClick={(event) => {
														event.preventDefault();
														setCurrent(label);
														if (isMobile) {
															setOpenMobile(false);
														}
													}}
												>
													<Icon aria-hidden />
													<span>
														{label}
														{label === "Reviews" && <span className="sr-only"> (3 unread)</span>}
													</span>
												</SidebarMenuButton>
												{label === "Reviews" && <SidebarMenuBadge aria-hidden>3</SidebarMenuBadge>}
											</SidebarMenuItem>
										))}
							</SidebarMenu>
						</SidebarGroup>
					))}
				</SidebarContent>
			</Sidebar>
			<SidebarInset>
				<main>
					<div className="flex h-12 items-center gap-2 border-b px-3 text-sm">
						<SidebarTrigger />
						<span className="truncate text-muted-foreground">Atlas Studio</span>
						<span aria-hidden className="text-muted-foreground">
							/
						</span>
						<span className="font-medium">{current}</span>
					</div>
					<div className="mx-auto max-w-3xl space-y-3 px-5 py-6 sm:px-8">
						<h1 className="text-xl type-display">{titles[current]}</h1>
						{settings ? (
							<p className="text-sm text-muted-foreground">
								You see {showMerged ? "all pull requests" : "open pull requests"} in Activity.
							</p>
						) : (
							<ul className="divide-y border-y text-sm">
								{changes
									.filter((change) => !activity || showMerged || !change.merged)
									.map(({ title, project, number, merged }) => {
										const Icon = merged ? GitMergeIcon : GitPullRequestIcon;
										return (
											<li key={number} className="flex items-start gap-3 py-3">
												<Icon
													aria-hidden
													className="mt-0.5 size-4 shrink-0 text-muted-foreground"
												/>
												<div>
													<p className="font-medium">{title}</p>
													<p className="mt-0.5 text-xs text-muted-foreground">
														{project} #{number} · {merged ? "Merged" : "Open"}
													</p>
												</div>
											</li>
										);
									})}
							</ul>
						)}
						{(settings || activity) && (
							<Button variant="outline" size="sm" onClick={() => setShowMerged(!showMerged)}>
								{showMerged ? "Hide merged" : "Show merged"}
							</Button>
						)}
					</div>
				</main>
			</SidebarInset>
		</>
	);
}

/** Tab follows the links in each group. Selecting a page moves the current marker. */
export const DesktopNavigation = meta.story({
	play: async ({ canvas, userEvent }) => {
		const navigation = within(canvas.getByRole("navigation", { name: "Primary" }));
		const workspace = within(navigation.getByRole("list", { name: "Workspace" }));
		const account = within(navigation.getByRole("list", { name: "Account" }));
		const activity = workspace.getByRole("link", { name: "Activity" });
		const reviews = workspace.getByRole("link", { name: "Reviews (3 unread)" });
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
		await userEvent.click(reviews);
		await expect(reviews).toHaveAttribute("aria-current", "page");
		await expect(activity).not.toHaveAttribute("data-active");
		await expect(canvas.getByRole("heading", { name: "Unread reviews" })).toBeVisible();
		await userEvent.click(activity);
		await expect(activity).toHaveAttribute("aria-current", "page");
	},
});

const onOpenChange = fn();
const railClick = fn();

/** Compare a cancelled toggle with one that changes the panel. */
export const TriggerEvents = meta.story({
	args: { dir: "ltr" },
	argTypes: { dir: { control: "inline-radio", options: ["ltr", "rtl"] } },
	parameters: { controls: { include: ["dir"] } },
	render: ({ dir }) => (
		<SidebarProvider
			dir={dir}
			onOpenChange={onOpenChange}
			className="relative min-h-24 items-center justify-center gap-6"
		>
			<SidebarTrigger onClick={(event) => event.preventDefault()} aria-label="Cancelled toggle" />
			<SidebarRail className="start-4" aria-label="Collapse from edge" onClick={railClick} />
			<SidebarRail
				className="end-0"
				aria-label="Keep panel open"
				onClick={(event) => event.preventDefault()}
			/>
			<SidebarTrigger />
		</SidebarProvider>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Toggle sidebar" });
		await userEvent.click(canvas.getByRole("button", { name: "Cancelled toggle" }));
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expect(onOpenChange).not.toHaveBeenCalled();
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expect(onOpenChange.mock.calls).toStrictEqual([[false], [true]]);
		await userEvent.click(canvas.getByRole("button", { name: "Keep panel open" }));
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await userEvent.click(canvas.getByRole("button", { name: "Collapse from edge" }));
		await expect(railClick).toHaveBeenCalledOnce();
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
	},
});

/** Only the shell takes the shortcut. A sidebar inside a page keeps its state. */
export const EmbeddedKeepsItsState = meta.story({
	render: () => (
		<>
			<SidebarProvider shortcut={SIDEBAR_SHORTCUT.keys[0]} className="min-h-0">
				<SidebarTrigger />
			</SidebarProvider>
			<SidebarProvider className="min-h-0">
				<SidebarTrigger aria-label="Toggle embedded navigation" />
			</SidebarProvider>
		</>
	),
	parameters: { controls: { disable: true }, docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.keyboard("{Control>}b{/Control}");
		await expect(canvas.getByRole("button", { name: "Toggle sidebar" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
		await expect(
			canvas.getByRole("button", { name: "Toggle embedded navigation" }),
		).toHaveAttribute("aria-expanded", "true");
	},
});

/** A folded menu keeps the focused link and reveals its tooltip. */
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
			navigation.getByRole("link", { name: "Reviews (3 unread)" }),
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
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
	},
});

/** The mobile sheet traps focus and returns it to its trigger on close. */
export const MobileNavigation = meta.story({
	parameters: { docs: { story: { inline: false, height: "32rem" } } },
	args: { id: "mobile-navigation", className: "mobile-panel", ref: fn() },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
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
		await expect(dialog).toHaveAttribute("id", "mobile-navigation");
		await expect(dialog).toHaveClass("mobile-panel");
		await expect(args.ref).toHaveBeenCalledWith(dialog);
		await expect(dialog).toHaveAttribute("data-open");
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await waitFor(async () => expect(dialog).toHaveFocus());
		await userEvent.tab();
		await expect(close).toHaveFocus();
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
		await waitFor(async () => expect(reopened).toHaveFocus());
		await userEvent.keyboard("{Control>}b{/Control}");
		await waitFor(async () => expect(trigger).toHaveAttribute("aria-expanded", "false"));

		await userEvent.click(trigger);
		const last = await screen.findByRole("dialog", { name: "Navigation" });
		await userEvent.click(within(last).getByRole("button", { name: "Close navigation" }));
		await waitFor(async () => expect(trigger).toHaveFocus());
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
	},
});

/** Right-to-left navigation starts at the right edge and keeps its tab order. */
export const RightToLeftNavigation = meta.story({
	args: { dir: "rtl", side: "right" },
	play: async ({ canvas, userEvent }) => {
		const nav = canvas.getByRole("navigation", { name: "Primary" });
		const navigation = within(nav);
		const activity = navigation.getByRole("link", { name: "Activity" });
		const reviews = navigation.getByRole("link", { name: "Reviews (3 unread)" });
		await expect(nav.closest("[data-slot=sidebar-container]")).toHaveAttribute("dir", "rtl");
		await expect(nav.getBoundingClientRect().right).toBe(window.innerWidth);
		await expect(getComputedStyle(activity).textAlign).toBe("start");
		await userEvent.tab();
		await expect(activity).toHaveFocus();
		await userEvent.tab();
		await expect(reviews).toHaveFocus();
	},
});

/** Hidden links leave the tab order until the navigation reopens. */
export const Offcanvas = meta.story({
	args: { collapsible: "offcanvas" },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Toggle sidebar" });
		const activity = canvas.getByRole("link", { name: "Activity" });
		await userEvent.click(trigger);
		await expect(activity).not.toBeVisible();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Hide merged" })).toHaveFocus();
		await userEvent.tab({ shift: true });
		await userEvent.keyboard("{Enter}");
		await expect(activity).toBeVisible();
		await userEvent.tab({ shift: true });
		await expect(canvas.getByRole("link", { name: "Settings" })).toHaveFocus();
	},
});

/** Loading rows reserve the same space as the links without adding tab stops. */
export const Loading = meta.story({
	render: (args) => (
		<SidebarProvider dir={args.dir}>
			<Workspace {...args} loading />
		</SidebarProvider>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("list", { name: "Workspace" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Toggle sidebar" })).toHaveFocus();
	},
});

/** The selected item and keyboard focus stay distinct on dark surfaces. */
export const DarkMode = meta.story({
	...DesktopNavigation.input,
	globals: { theme: "dark" },
});
