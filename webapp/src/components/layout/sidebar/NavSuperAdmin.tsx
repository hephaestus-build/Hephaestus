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
	LifeBuoy,
	ScrollText,
	ShieldCheck,
	Settings2,
	Users,
} from "lucide-react";

import { hasText } from "@/lib/text";

import { GitHubIcon } from "@/components/icons/brand";
import { ADMIN_NAV_LABELS } from "@/components/layout/sidebar/admin-nav-labels";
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
			{
				to: "/admin/provider-resource-cleanup",
				label: "Provider resource cleanup",
				icon: ShieldCheck,
				tooltip: "Review unfinished provider resource cleanup",
			},
			{ to: "/admin/users", label: "Users", icon: Users, tooltip: "Manage accounts" },
			{
				to: "/admin/person-data",
				label: "Person data",
				icon: ShieldCheck,
				tooltip: "Access and erasure requests",
			},
			{
				to: "/admin/support-shares",
				label: "Support shares",
				icon: LifeBuoy,
				tooltip: "Questions people shared with you",
			},
			{
				to: "/admin/research",
				label: "Research datasets",
				icon: FlaskConical,
				tooltip: "Release consented datasets and record removals",
			},
			{ to: "/admin/workspaces", label: "Workspaces", icon: Building2, tooltip: "All workspaces" },
			{
				to: "/admin/github-installations",
				label: "GitHub installations",
				icon: GitHubIcon,
				tooltip: "Adopt or decline GitHub App installations",
			},
			{
				to: "/admin/login-providers",
				label: "Login providers",
				icon: KeyRound,
				tooltip: "Sign-in options",
			},
		],
	},
	{
		label: "Practices",
		items: [
			{
				to: "/admin/catalog",
				label: "Practice catalog",
				icon: LibraryBig,
				tooltip: "What new workspaces receive",
			},
		],
	},
	{
		label: "Product feedback",
		items: [
			{
				to: "/admin/feedback",
				label: "Reports",
				icon: MessageSquareText,
				tooltip: "Ideas and bug reports about Hephaestus",
			},
		],
	},
	{
		label: "AI",
		items: [
			{
				to: "/admin/models",
				label: ADMIN_NAV_LABELS.models,
				icon: BrainCircuit,
				tooltip: "Providers and shared models",
			},
			{
				to: "/admin/usage",
				label: ADMIN_NAV_LABELS.usage,
				icon: CircleDollarSign,
				tooltip: "AI spend and budget caps",
			},
		],
	},
	{
		label: "Operations",
		items: [
			{
				to: "/admin/audit",
				label: ADMIN_NAV_LABELS.audit,
				icon: ScrollText,
				tooltip: "Who did what, and when",
			},
			{
				to: "/admin/failed-events",
				label: "Failed events",
				icon: Inbox,
				tooltip: "Installation events that no workspace owns",
			},
			{
				to: "/admin/settings",
				label: "Instance settings",
				icon: Settings2,
				tooltip: "Silent mode and instance controls",
			},
		],
	},
] as const;

interface NavSuperAdminProps {
	/** Eligible member workspace to return to; instance administration itself remains global. */
	workspaceSlug?: string;
}

/**
 * The instance-admin (APP_ADMIN) sidebar. Workspace-independent — no workspace switcher — so an
 * admin with zero workspaces can still reach it, and never interleaved with the per-workspace
 * admin nav.
 */
export function NavSuperAdmin({ workspaceSlug }: NavSuperAdminProps) {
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
				<SidebarGroupLabel>Instance administration</SidebarGroupLabel>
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
									tooltip={item.tooltip}
									isActive={matchRoute({ to: item.to, fuzzy: true }) !== false}
									render={<Link to={item.to} />}
								>
									<item.icon />
									<span>{item.label}</span>
								</SidebarMenuButton>
							</SidebarMenuItem>
						))}
					</SidebarMenu>
				</SidebarGroup>
			))}
		</NavContextHeader>
	);
}
