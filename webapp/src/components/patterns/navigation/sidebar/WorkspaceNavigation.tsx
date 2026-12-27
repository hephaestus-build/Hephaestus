import { Link, useMatchRoute } from "@tanstack/react-router";
import { Fragment } from "react";

import { memberPageIcons } from "@/components/patterns/navigation/member-page-icons";
import {
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarSeparator,
} from "@/components/ui/sidebar";
import { type MemberNavigation, memberPages } from "@/lib/commands/member-pages";
import { PAGE_LABELS } from "@/lib/navigation-labels";

/** Keep personal work separate from the activity and practices visible across the workspace. */
export function WorkspaceNavigation({
	conversationUnread = false,
	...workspace
}: MemberNavigation & { conversationUnread?: boolean }) {
	const matchRoute = useMatchRoute();
	const pages = memberPages(workspace);
	return (
		<>
			{(["You", "Workspace"] as const).map((group) => (
				<Fragment key={group}>
					{group === "Workspace" && (
						<SidebarSeparator className="hidden group-data-[collapsible=icon]:block" />
					)}
					<SidebarGroup>
						<SidebarGroupLabel>{group}</SidebarGroupLabel>
						<SidebarMenu aria-label={group}>
							{pages[group].map(({ id, link }) => {
								const label = PAGE_LABELS[id];
								const Icon = memberPageIcons[id];
								const conversation = id === "ask-hephaestus";
								const unread = conversation && conversationUnread;
								const name = unread ? `${label}, new answer` : label;
								return (
									<SidebarMenuItem key={id}>
										<SidebarMenuButton
											tooltip={name}
											aria-label={unread ? name : undefined}
											data-agent-confirm={
												conversation
													? "Opens your conversation with Hephaestus and marks its answers read."
													: undefined
											}
											isActive={Boolean(matchRoute({ ...link, fuzzy: true }))}
											render={<Link {...link} />}
										>
											<Icon aria-hidden />
											{unread && (
												<span
													aria-hidden
													className="absolute start-5 top-1.5 size-2 rounded-full bg-primary ring-2 ring-sidebar"
												/>
											)}
											<span>{label}</span>
										</SidebarMenuButton>
									</SidebarMenuItem>
								);
							})}
						</SidebarMenu>
					</SidebarGroup>
				</Fragment>
			))}
		</>
	);
}
