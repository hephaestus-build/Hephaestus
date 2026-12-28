import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import {
	ChevronLeftIcon,
	ChevronRightIcon,
	CircleQuestionMarkIcon,
	LogOutIcon,
	MessageSquarePlusIcon,
} from "lucide-react";
import { type Ref, useRef, useState } from "react";

import { pageIcons } from "@/components/patterns/navigation/page-icons";
import { PersonAvatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuSub,
	DropdownMenuSubContent,
	DropdownMenuSubTrigger,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { DotSeparator } from "@/components/ui/separator";
import {
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	useSidebar,
} from "@/components/ui/sidebar";
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { settingsLink } from "@/lib/commands/settings-pages";
import { focusOnArrival } from "@/lib/focus-on-arrival";
import { GET_STARTED_ID, getStartedHeading } from "@/lib/get-started-id";
import { FEEDBACK_SHORTCUT } from "@/lib/keyboard-shortcuts";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { firstNonBlank, hasText } from "@/lib/text";

import { HelpEntries, type HelpEntriesProps, Keys } from "./HelpEntries";
import { RunningVersion, type RunningVersionProps } from "./RunningVersion";

export interface AccountMenuProps {
	name?: string;
	username?: string;
	email?: string;
	avatarUrl?: string;
	/** The workspace that the shell shows, which the global pages keep. */
	workspaceSlug?: string;
	/** An instance admin reaches instance administration from here. */
	isAppAdmin?: boolean;
	/** Product feedback that waits for an instance admin. */
	waitingReports?: number;
	help: HelpEntriesProps;
	onSendFeedback: () => void;
	running: RunningVersionProps;
	/** The row, where focus returns from what the menu opened. */
	ref?: Ref<HTMLButtonElement>;
	onSignOut: () => void;
}

/** The person at the foot of the sidebar, with everything that is not a page of the workspace. */
export function AccountMenu({
	name,
	username,
	email,
	avatarUrl,
	workspaceSlug,
	isAppAdmin = false,
	waitingReports = 0,
	help,
	onSendFeedback,
	running,
	ref,
	onSignOut,
}: AccountMenuProps) {
	const { isMobile, setOpenMobile } = useSidebar();
	const [helpInPlace, setHelpInPlace] = useState(false);
	// The entry that the person pressed leaves the menu, so the focus goes to the one in its place.
	const leftHelp = useRef(false);
	const choseGetStarted = useRef(false);
	// These open something over the page, so a phone's navigation closes first.
	const leaveFor = (open: () => void) => () => {
		setOpenMobile(false);
		open();
	};
	const helpEntries = (
		<HelpEntries {...help} onShowKeyboardShortcuts={leaveFor(help.onShowKeyboardShortcuts)} />
	);
	const shownName = firstNonBlank(name, username) ?? "Your account";
	const waiting = isAppAdmin && waitingReports > 0;
	const search = { chromeWorkspace: workspaceSlug };
	const SettingsIcon = pageIcons["user-settings"];
	const InstanceIcon = pageIcons["instance-administration"];
	return (
		<SidebarMenu>
			<SidebarMenuItem>
				<DropdownMenu
					onAction={(value) => {
						choseGetStarted.current = value === GET_STARTED_ID;
					}}
					onOpenChange={(open) => {
						if (open) {
							choseGetStarted.current = false;
							leftHelp.current = false;
							setHelpInPlace(false);
						}
					}}
				>
					<DropdownMenuTrigger
						ref={ref}
						render={<SidebarMenuButton size="lg" tooltip={shownName} />}
					>
						<span className="relative">
							<PersonAvatar size="sm" person={{ avatarUrl, name, login: username }} />
							{waiting && (
								<WaitingDot className="absolute -end-0.5 -top-0.5 hidden ring-2 ring-sidebar group-data-[collapsible=icon]:block" />
							)}
						</span>
						<span className="min-w-0 flex-1 truncate font-medium group-data-[collapsible=icon]:sr-only">
							{shownName}
						</span>
						{waiting && (
							<>
								<WaitingDot className="me-1 group-data-[collapsible=icon]:hidden" />
								<span className="sr-only">{reportsWaiting(waitingReports)}</span>
							</>
						)}
					</DropdownMenuTrigger>
					<DropdownMenuContent
						size="lg"
						side="top"
						align="start"
						sideOffset={4}
						className="w-64"
						finalFocus={() => (choseGetStarted.current ? getStartedHeading() : undefined)}
					>
						{helpInPlace ? (
							<>
								<DropdownMenuItem
									closeOnSelect={false}
									aria-label="Help, back to the menu"
									ref={focusOnArrival}
									onSelect={() => {
										leftHelp.current = true;
										setHelpInPlace(false);
									}}
								>
									<ChevronLeftIcon aria-hidden className="rtl:rotate-180" />
									<span className="font-medium">Help</span>
								</DropdownMenuItem>
								<DropdownMenuSeparator />
								{helpEntries}
							</>
						) : (
							<>
								<DropdownMenuGroup>
									<DropdownMenuLabel className="grid gap-0.5 py-1.5 font-normal">
										<span className="text-sm font-medium wrap-anywhere text-popover-foreground">
											{shownName}
										</span>
										{hasText(email) && <span className="wrap-anywhere">{email}</span>}
									</DropdownMenuLabel>
								</DropdownMenuGroup>
								<DropdownMenuSeparator />
								<DropdownMenuGroup>
									<DropdownMenuItem render={<Link {...settingsLink("menu")} />}>
										{SettingsIcon && <SettingsIcon aria-hidden />}
										<span>{PAGE_LABELS["user-settings"]}</span>
									</DropdownMenuItem>
									{isAppAdmin && (
										<DropdownMenuItem render={<Link to="/admin" search={search} />}>
											{InstanceIcon && <InstanceIcon aria-hidden />}
											<span>{PAGE_LABELS["instance-administration"]}</span>
											{waiting && (
												<Badge variant="secondary" className="ms-auto">
													<span aria-hidden>{waitingReports > 99 ? "99+" : waitingReports}</span>
													<span className="sr-only">{reportsWaiting(waitingReports)}</span>
												</Badge>
											)}
										</DropdownMenuItem>
									)}
								</DropdownMenuGroup>
								<DropdownMenuSeparator />
								<DropdownMenuGroup>
									<DropdownMenuItem onSelect={leaveFor(onSendFeedback)}>
										<MessageSquarePlusIcon aria-hidden />
										<span>Send feedback</span>
										<Keys shortcut={FEEDBACK_SHORTCUT} />
									</DropdownMenuItem>
									{isMobile ? (
										<DropdownMenuItem
											closeOnSelect={false}
											ref={(entry) => {
												if (leftHelp.current) {
													focusOnArrival(entry);
												}
											}}
											onSelect={() => setHelpInPlace(true)}
										>
											<CircleQuestionMarkIcon aria-hidden />
											<span>Help</span>
											<ChevronRightIcon
												aria-hidden
												className="ms-auto text-muted-foreground rtl:rotate-180"
											/>
										</DropdownMenuItem>
									) : (
										<DropdownMenuSub>
											<DropdownMenuSubTrigger>
												<CircleQuestionMarkIcon aria-hidden />
												<span>Help</span>
											</DropdownMenuSubTrigger>
											<DropdownMenuSubContent
												size="lg"
												align="end"
												sideOffset={10}
												className="w-56"
											>
												{helpEntries}
											</DropdownMenuSubContent>
										</DropdownMenuSub>
									)}
								</DropdownMenuGroup>
								<DropdownMenuSeparator />
								<DropdownMenuItem onSelect={onSignOut}>
									<LogOutIcon aria-hidden />
									<span>Sign out</span>
								</DropdownMenuItem>
								<DropdownMenuSeparator />
								<DropdownMenuGroup aria-label="This server">
									<div className="flex items-center justify-between gap-2">
										<div className="flex shrink-0 items-center">
											<DropdownMenuItem variant="quiet" render={<Link to="/privacy" />}>
												{PAGE_LABELS.privacy}
											</DropdownMenuItem>
											<DotSeparator muted />
											<DropdownMenuItem variant="quiet" render={<Link to="/imprint" />}>
												{PAGE_LABELS.imprint}
											</DropdownMenuItem>
										</div>
										<RunningVersion {...running} />
									</div>
								</DropdownMenuGroup>
							</>
						)}
					</DropdownMenuContent>
				</DropdownMenu>
			</SidebarMenuItem>
		</SidebarMenu>
	);
}

function WaitingDot({ className }: { className?: string }) {
	return <span aria-hidden className={cn("size-2 shrink-0 rounded-full bg-primary", className)} />;
}
