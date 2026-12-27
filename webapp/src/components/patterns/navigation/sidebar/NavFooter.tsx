import { Link, useLocation, useMatchRoute } from "@tanstack/react-router";
import { Inbox, ShieldCheck, SlidersHorizontal, UserRoundCog } from "lucide-react";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import {
	SidebarMenu,
	SidebarMenuBadge,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarSeparator,
} from "@/components/ui/sidebar";

interface NavFooterProps {
	isAppAdmin?: boolean;
	/** Product feedback that waits in the instance console, where only this row leads an admin. */
	waitingReports?: number;
	workspaceSlug?: string;
}

function waitingLabel(count: number): string {
	return `${PAGE_LABELS.reports}, ${count} ${count === 1 ? "report" : "reports"} waiting`;
}

export function NavFooter({
	isAppAdmin = false,
	waitingReports = 0,
	workspaceSlug,
}: NavFooterProps) {
	// Changing the AI choice ends on the page the reader left, never on the setup page itself.
	const matchRoute = useMatchRoute();
	const returnTo = useLocation().href;
	return (
		<>
			{isAppAdmin && (
				<>
					<SidebarMenu>
						{waitingReports > 0 && (
							<SidebarMenuItem>
								<SidebarMenuButton
									tooltip={waitingLabel(waitingReports)}
									aria-label={waitingLabel(waitingReports)}
									render={<Link to="/admin/feedback" search={{ chromeWorkspace: workspaceSlug }} />}
								>
									<Inbox aria-hidden />
									<span>{PAGE_LABELS.reports}</span>
								</SidebarMenuButton>
								<SidebarMenuBadge aria-hidden>
									{waitingReports > 99 ? "99+" : waitingReports}
								</SidebarMenuBadge>
							</SidebarMenuItem>
						)}
						<SidebarMenuItem>
							<SidebarMenuButton
								tooltip={PAGE_LABELS["instance-administration"]}
								render={<Link to="/admin" search={{ chromeWorkspace: workspaceSlug }} />}
							>
								<ShieldCheck aria-hidden />
								<span>{PAGE_LABELS["instance-administration"]}</span>
							</SidebarMenuButton>
						</SidebarMenuItem>
					</SidebarMenu>
					<SidebarSeparator />
				</>
			)}
			<SidebarMenu>
				{hasText(workspaceSlug) && (
					<SidebarMenuItem>
						<SidebarMenuButton
							isActive={Boolean(matchRoute({ to: "/w/$workspaceSlug/onboarding" }))}
							tooltip={PAGE_LABELS["ai-choice"]}
							render={
								<Link
									to="/w/$workspaceSlug/onboarding"
									params={{ workspaceSlug }}
									search={{ returnTo }}
								/>
							}
						>
							<SlidersHorizontal aria-hidden />
							<span>{PAGE_LABELS["ai-choice"]}</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				)}
				<SidebarMenuItem>
					<SidebarMenuButton
						isActive={Boolean(matchRoute({ to: "/settings" }))}
						tooltip={PAGE_LABELS["user-settings"]}
						render={<Link to="/settings" search={{ chromeWorkspace: workspaceSlug }} />}
					>
						<UserRoundCog aria-hidden />
						<span>{PAGE_LABELS["user-settings"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
			</SidebarMenu>
		</>
	);
}
