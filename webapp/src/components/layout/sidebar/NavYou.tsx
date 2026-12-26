import { Link, useMatchRoute } from "@tanstack/react-router";
import { Activity, Compass, MessageCircle, Milestone } from "lucide-react";

import { ASK_HEPHAESTUS_LABEL } from "@/components/brand/HephaestusMark";
import {
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
} from "@/components/ui/sidebar";

export function NavYou({
	workspaceSlug,
	practicesEnabled,
	showConversation,
}: {
	workspaceSlug: string;
	practicesEnabled: boolean;
	showConversation: boolean;
}) {
	const matchRoute = useMatchRoute();
	return (
		<SidebarGroup>
			<SidebarGroupLabel>You</SidebarGroupLabel>
			<SidebarMenu aria-label="You">
				{practicesEnabled && (
					<SidebarMenuItem>
						<SidebarMenuButton
							tooltip="Practice profile"
							isActive={Boolean(
								matchRoute({ to: "/w/$workspaceSlug/practice-profile", fuzzy: true }),
							)}
							render={<Link to="/w/$workspaceSlug/practice-profile" params={{ workspaceSlug }} />}
						>
							<Compass aria-hidden />
							<span>Practice profile</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				)}
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip="Activity"
						isActive={Boolean(matchRoute({ to: "/w/$workspaceSlug/activity", fuzzy: true }))}
						render={<Link to="/w/$workspaceSlug/activity" params={{ workspaceSlug }} />}
					>
						<Activity aria-hidden />
						<span>Activity</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip="Your Mentoring Plans"
						isActive={Boolean(matchRoute({ to: "/w/$workspaceSlug/mentoring-plans", fuzzy: true }))}
						render={<Link to="/w/$workspaceSlug/mentoring-plans" params={{ workspaceSlug }} />}
					>
						<Milestone aria-hidden />
						<span>Your Mentoring Plans</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				{showConversation && (
					<SidebarMenuItem>
						<SidebarMenuButton
							tooltip={ASK_HEPHAESTUS_LABEL}
							isActive={Boolean(matchRoute({ to: "/w/$workspaceSlug/conversation", fuzzy: true }))}
							render={<Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />}
						>
							<MessageCircle aria-hidden />
							<span>{ASK_HEPHAESTUS_LABEL}</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				)}
			</SidebarMenu>
		</SidebarGroup>
	);
}
