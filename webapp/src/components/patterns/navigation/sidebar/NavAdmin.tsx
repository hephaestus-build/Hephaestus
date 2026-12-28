import { Link, useMatchRoute } from "@tanstack/react-router";
import {
	BookUser,
	BrainCircuit,
	CircleDollarSign,
	ClipboardCheck,
	Handshake,
	LayoutGridIcon,
	ListChecks,
	Milestone,
	PlugZapIcon,
	ScanEye,
	ScrollText,
	Settings2,
	Network,
	Users,
	Workflow,
} from "lucide-react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { NavSection } from "@/components/patterns/navigation/sidebar/NavSection";
import {
	SidebarGroup,
	SidebarGroupLabel,
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarMenuSubButton,
	SidebarMenuSubItem,
} from "@/components/ui/sidebar";

export interface NavAdminProps {
	workspaceSlug: string;
	isOwner?: boolean;
	integrationKinds: readonly IntegrationCatalogEntry["kind"][];
	scmProviderType?: "GITHUB" | "GITLAB";
}

export function NavAdmin({
	workspaceSlug,
	integrationKinds,
	isOwner = false,
	scmProviderType = "GITHUB",
}: NavAdminProps) {
	const matchRoute = useMatchRoute();

	const onWorkspaceSettings = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/settings", fuzzy: false }),
	);
	const onMembers = Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/members", fuzzy: true }));
	const onTeams = Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/teams", fuzzy: true }));
	const onTeamProjects = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/team-projects", fuzzy: true }),
	);
	const onMentoringPlans = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/mentoring-plans", fuzzy: true }),
	);
	const onReview = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/practices/review", fuzzy: true }),
	);
	const onReviews = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/practices/reviews", fuzzy: true }),
	);
	const onSection = Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/practices", fuzzy: true }));
	const onCatalog = onSection && !onReview && !onReviews;

	const onIntegrationsScm = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/integrations/scm", fuzzy: true }),
	);
	const onIntegrationsSlack = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/integrations/slack", fuzzy: true }),
	);
	const onIntegrationsOutline = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/integrations/outline", fuzzy: true }),
	);
	const onIntegrationsSection = Boolean(
		matchRoute({ to: "/w/$workspaceSlug/admin/integrations", fuzzy: true }),
	);
	const onIntegrationsOverview =
		onIntegrationsSection && !onIntegrationsScm && !onIntegrationsSlack && !onIntegrationsOutline;
	const onModels = Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/models", fuzzy: true }));
	const onUsage = Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/usage", fuzzy: true }));
	const onAudit = Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/audit", fuzzy: true }));
	const ScmIcon = scmProviderType === "GITLAB" ? GitLabIcon : GitHubIcon;
	const scmLabel = scmProviderType === "GITLAB" ? "GitLab" : "GitHub";
	const scmKind = scmProviderType === "GITLAB" ? "GITLAB" : "GITHUB";

	return (
		<SidebarGroup>
			<SidebarGroupLabel>Administration</SidebarGroupLabel>
			<SidebarMenu aria-label="Administration">
				<NavSection
					label="Practices"
					icon={<ClipboardCheck />}
					active={onSection}
					// The section opens on what the reviews need from the admin; setup is the occasional visit.
					landingLink={
						<Link
							to="/w/$workspaceSlug/admin/practices/reviews/overview"
							params={{ workspaceSlug }}
						/>
					}
				>
					<SidebarMenuSubItem>
						<SidebarMenuSubButton
							isActive={onReviews}
							render={
								// The overview holds the approval queue the count promises. The entry stays current
								// on every reviews tab, which the link's own match on the overview would not say.
								<Link
									to="/w/$workspaceSlug/admin/practices/reviews/overview"
									params={{ workspaceSlug }}
								/>
							}
						>
							<Workflow />
							<span>{PAGE_LABELS["practice-reviews"]}</span>
						</SidebarMenuSubButton>
					</SidebarMenuSubItem>
					<SidebarMenuSubItem>
						<SidebarMenuSubButton
							isActive={onCatalog}
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices"
									params={{ workspaceSlug }}
									activeOptions={{ exact: true }}
								/>
							}
						>
							<ListChecks />
							<span>{PAGE_LABELS["practice-setup"]}</span>
						</SidebarMenuSubButton>
					</SidebarMenuSubItem>
					<SidebarMenuSubItem>
						<SidebarMenuSubButton
							isActive={onReview}
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices/review"
									params={{ workspaceSlug }}
									search={{}}
								/>
							}
						>
							<ScanEye />
							<span>{PAGE_LABELS["review-settings"]}</span>
						</SidebarMenuSubButton>
					</SidebarMenuSubItem>
				</NavSection>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS.members}
						isActive={onMembers}
						render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
					>
						<BookUser />
						<span>{PAGE_LABELS.members}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["team-setup"]}
						isActive={onTeams}
						render={<Link to="/w/$workspaceSlug/admin/teams" params={{ workspaceSlug }} />}
					>
						<Network />
						<span>{PAGE_LABELS["team-setup"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["team-projects"]}
						isActive={onTeamProjects}
						render={<Link to="/w/$workspaceSlug/admin/team-projects" params={{ workspaceSlug }} />}
					>
						<Users />
						<span>{PAGE_LABELS["team-projects"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["mentoring-plans"]}
						isActive={onMentoringPlans}
						render={
							<Link to="/w/$workspaceSlug/admin/mentoring-plans" params={{ workspaceSlug }} />
						}
					>
						<Milestone />
						<span>{PAGE_LABELS["mentoring-plans"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				{isOwner && (
					<SidebarMenuItem>
						<SidebarMenuButton
							tooltip={PAGE_LABELS["member-onboarding"]}
							isActive={Boolean(matchRoute({ to: "/w/$workspaceSlug/admin/onboarding" }))}
							render={<Link to="/w/$workspaceSlug/admin/onboarding" params={{ workspaceSlug }} />}
						>
							<Handshake />
							<span>{PAGE_LABELS["member-onboarding"]}</span>
						</SidebarMenuButton>
					</SidebarMenuItem>
				)}
				<NavSection
					label={PAGE_LABELS.integrations}
					icon={<PlugZapIcon />}
					active={onIntegrationsSection}
					landingLink={
						<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />
					}
				>
					<SidebarMenuSubItem>
						<SidebarMenuSubButton
							isActive={onIntegrationsOverview}
							render={
								<Link
									to="/w/$workspaceSlug/admin/integrations"
									params={{ workspaceSlug }}
									// Failed events has no entry of its own, so this link also matches that page.
									activeOptions={{ exact: !onIntegrationsOverview }}
								/>
							}
						>
							<LayoutGridIcon />
							<span>Overview</span>
						</SidebarMenuSubButton>
					</SidebarMenuSubItem>
					{integrationKinds.includes(scmKind) && (
						<SidebarMenuSubItem>
							<SidebarMenuSubButton
								isActive={onIntegrationsScm}
								render={
									<Link to="/w/$workspaceSlug/admin/integrations/scm" params={{ workspaceSlug }} />
								}
							>
								<ScmIcon />
								<span>{scmLabel}</span>
							</SidebarMenuSubButton>
						</SidebarMenuSubItem>
					)}
					{integrationKinds.includes("SLACK") && (
						<SidebarMenuSubItem>
							<SidebarMenuSubButton
								isActive={onIntegrationsSlack}
								render={
									<Link
										to="/w/$workspaceSlug/admin/integrations/slack"
										params={{ workspaceSlug }}
									/>
								}
							>
								<SlackIcon />
								<span>Slack</span>
							</SidebarMenuSubButton>
						</SidebarMenuSubItem>
					)}
					{integrationKinds.includes("OUTLINE") && (
						<SidebarMenuSubItem>
							<SidebarMenuSubButton
								isActive={onIntegrationsOutline}
								render={
									<Link
										to="/w/$workspaceSlug/admin/integrations/outline"
										params={{ workspaceSlug }}
									/>
								}
							>
								<OutlineIcon />
								<span>Outline</span>
							</SidebarMenuSubButton>
						</SidebarMenuSubItem>
					)}
				</NavSection>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["workspace-ai-models"]}
						isActive={onModels}
						render={<Link to="/w/$workspaceSlug/admin/models" params={{ workspaceSlug }} />}
					>
						<BrainCircuit />
						<span>{PAGE_LABELS["workspace-ai-models"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["workspace-ai-usage"]}
						isActive={onUsage}
						render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
					>
						<CircleDollarSign />
						<span>{PAGE_LABELS["workspace-ai-usage"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["workspace-audit-log"]}
						isActive={onAudit}
						render={
							<Link to="/w/$workspaceSlug/admin/audit" params={{ workspaceSlug }} search={{}} />
						}
					>
						<ScrollText />
						<span>{PAGE_LABELS["workspace-audit-log"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
				<SidebarMenuItem>
					<SidebarMenuButton
						tooltip={PAGE_LABELS["workspace-settings"]}
						isActive={onWorkspaceSettings}
						render={<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />}
					>
						<Settings2 />
						<span>{PAGE_LABELS["workspace-settings"]}</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
			</SidebarMenu>
		</SidebarGroup>
	);
}
