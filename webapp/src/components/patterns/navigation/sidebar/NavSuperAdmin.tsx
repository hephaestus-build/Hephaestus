import { Link, useMatchRoute } from "@tanstack/react-router";
import {
	BrainCircuit,
	Building2,
	CircleDollarSign,
	FlaskConical,
	Gauge,
	Inbox,
	MessageSquareText,
	KeyRound,
	LibraryBig,
	ListRestart,
	ScrollText,
	ShieldCheck,
	Settings2,
	Users,
} from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { hasText } from "@/lib/text";

import { GitHubIcon } from "@/components/icons/brand";
import {
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
} from "@/components/ui/sidebar";

import { NavContextHeader } from "./NavContextHeader";

const ADMIN_NAV_GROUPS = [
	{
		label: "Access",
		items: [
			{ to: "/admin/users", label: PAGE_LABELS.users, icon: Users },
			{ to: "/admin/workspaces", label: PAGE_LABELS["instance-workspaces"], icon: Building2 },
			{ to: "/admin/login-providers", label: PAGE_LABELS["login-providers"], icon: KeyRound },
			{
				to: "/admin/github-installations",
				label: PAGE_LABELS["github-installations"],
				icon: GitHubIcon,
			},
		],
	},
	{
		label: "Data and privacy",
		items: [
			{ to: "/admin/person-data", label: PAGE_LABELS["person-data"], icon: ShieldCheck },
			{ to: "/admin/research", label: PAGE_LABELS["research-datasets"], icon: FlaskConical },
		],
	},
	{
		label: "Configuration",
		items: [
			{ to: "/admin/catalog", label: PAGE_LABELS["practice-catalog"], icon: LibraryBig },
			{ to: "/admin/models", label: PAGE_LABELS["instance-ai-models"], icon: BrainCircuit },
			{ to: "/admin/usage", label: PAGE_LABELS["instance-ai-usage"], icon: CircleDollarSign },
			{ to: "/admin/settings", label: PAGE_LABELS["instance-settings"], icon: Settings2 },
		],
	},
	{
		label: "Operations",
		items: [
			{ to: "/admin/feedback", label: PAGE_LABELS.reports, icon: MessageSquareText },
			{ to: "/admin/audit", label: PAGE_LABELS["instance-audit-log"], icon: ScrollText },
			{ to: "/admin/failed-events", label: PAGE_LABELS["instance-failed-events"], icon: Inbox },
			{
				to: "/admin/provider-resource-cleanup",
				label: PAGE_LABELS["provider-resource-cleanup"],
				icon: ListRestart,
			},
		],
	},
] as const;

interface NavSuperAdminProps {
	waitingReports?: number;
	/** Eligible member workspace to return to; instance administration itself remains global. */
	workspaceSlug?: string;
}

/**
 * The instance-admin (APP_ADMIN) sidebar. Workspace-independent — no workspace switcher — so an
 * admin with zero workspaces can still reach it, and never interleaved with the per-workspace
 * admin nav.
 */
export function NavSuperAdmin({ workspaceSlug, waitingReports = 0 }: NavSuperAdminProps) {
	const matchRoute = useMatchRoute();
	return (
		<NavContextHeader
			title="Back to app"
			backLink={
				hasText(workspaceSlug) ? (
					<Link to="/w/$workspaceSlug" params={{ workspaceSlug }} className="font-semibold" />
				) : (
					<Link to="/" className="font-semibold" />
				)
			}
		>
			<SidebarGroup>
				<SidebarGroupLabel>{PAGE_LABELS["instance-administration"]}</SidebarGroupLabel>
				<SidebarMenu>
					<SidebarMenuItem>
						<SidebarMenuButton
							tooltip="Instance overview"
							isActive={matchRoute({ to: "/admin" }) !== false}
							render={<Link to="/admin" activeOptions={{ exact: true }} />}
						>
							<Gauge />
							<span>Overview</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				</SidebarMenu>
			</SidebarGroup>
			{ADMIN_NAV_GROUPS.map((group) => (
				<SidebarGroup key={group.label}>
					<SidebarGroupLabel>{group.label}</SidebarGroupLabel>
					<SidebarMenu>
						{group.items.map((item) => (
							<SidebarMenuItem key={item.to}>
								<SidebarMenuButton
									className="[&>span:last-child]:wrap-anywhere [&>span:last-child]:whitespace-normal"
									isActive={matchRoute({ to: item.to, fuzzy: true }) !== false}
									render={<Link to={item.to} />}
								>
									<item.icon />
									<span>{item.label}</span>
									{item.to === "/admin/feedback" && waitingReports > 0 && (
										<Badge variant="secondary" className="ms-auto">
											{waitingReports}
											<span className="sr-only">
												{" "}
												{waitingReports === 1 ? "report waiting" : "reports waiting"}
											</span>
										</Badge>
									)}
								</SidebarMenuButton>
							</SidebarMenuItem>
						))}
					</SidebarMenu>
				</SidebarGroup>
			))}
		</NavContextHeader>
	);
}
