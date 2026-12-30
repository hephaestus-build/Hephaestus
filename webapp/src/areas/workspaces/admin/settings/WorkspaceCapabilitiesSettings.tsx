import { Link } from "@tanstack/react-router";
import { CheckIcon, ChevronRight, MinusIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import { ConversationIcon, ReviewIcon, WorkIcon } from "@/components/icons/concept-icons";
import { Section } from "@/components/patterns/page/Section";
import { teamSetupLabel } from "@/integrations/items/team-noun";

import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";

export interface WorkspaceCapabilitiesSettingsProps {
	workspaceSlug: string;
	/** Whether practice reviews run here; the switch itself lives with the review settings. */
	practicesEnabled: boolean;
}

/**
 * Where each capability of the workspace is decided. Nothing here is a switch: a second copy of a
 * control that lives on its own settings page would be a second place to disagree with it.
 */
export function WorkspaceCapabilitiesSettings({
	workspaceSlug,
	practicesEnabled,
}: WorkspaceCapabilitiesSettingsProps) {
	return (
		<Section size="lg" title="Capabilities">
			<ItemGroup variant="outline" render={<ul />}>
				<Capability
					icon={<WorkIcon />}
					title="Activity"
					status={<Badge variant="secondary">Always on</Badge>}
					description="Members can see their own work and the work of the workspace."
				>
					<div className="mt-1 grid gap-2 text-sm text-muted-foreground">
						<div>
							Show or hide members in{" "}
							<InlineLink
								tone="prose"
								render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
							>
								Members
							</InlineLink>
							, and teams, groups, repositories and projects in{" "}
							<InlineLink
								tone="prose"
								render={<Link to="/w/$workspaceSlug/admin/teams" params={{ workspaceSlug }} />}
							>
								{teamSetupLabel}
							</InlineLink>
							.
						</div>
						<div>
							Hide nonmembers in{" "}
							<InlineLink
								tone="prose"
								render={
									<Link
										to="/w/$workspaceSlug/work"
										params={{ workspaceSlug }}
										search={{ view: "workspace" }}
									/>
								}
							>
								Work
							</InlineLink>
							. Show them again in{" "}
							<InlineLink
								tone="prose"
								render={
									<Link
										to="/w/$workspaceSlug/admin/settings"
										params={{ workspaceSlug }}
										hash="hidden-people"
									/>
								}
							>
								Hidden people
							</InlineLink>
							.
						</div>
					</div>
				</Capability>
				<Capability
					icon={<ReviewIcon />}
					title="Practice reviews"
					status={
						practicesEnabled ? (
							<Badge variant="success">
								<CheckIcon aria-hidden />
								On
							</Badge>
						) : (
							<Badge variant="secondary">
								<MinusIcon aria-hidden />
								Off
							</Badge>
						)
					}
					description={
						practicesEnabled
							? "Hephaestus checks work against your workspace’s practices."
							: "Choose practices and set up a review model before you turn on reviews."
					}
					action={
						<CapabilityLink
							link={
								<Link to="/w/$workspaceSlug/admin/practices/review" params={{ workspaceSlug }} />
							}
						>
							Review settings
						</CapabilityLink>
					}
				/>
				<Capability
					icon={<ConversationIcon />}
					title="Ask Hephaestus"
					description="Set up a conversation model so members can ask Hephaestus for help. Each member’s AI choice still applies."
					action={
						<CapabilityLink
							link={<Link to="/w/$workspaceSlug/admin/models" params={{ workspaceSlug }} />}
						>
							AI models
						</CapabilityLink>
					}
				/>
			</ItemGroup>
		</Section>
	);
}

function Capability({
	icon,
	title,
	description,
	status,
	children,
	action,
}: {
	icon: ReactNode;
	title: string;
	description: string;
	status?: ReactNode;
	children?: ReactNode;
	action?: ReactNode;
}) {
	return (
		<Item render={<li />} variant="row">
			<ItemMedia variant="icon" className="text-muted-foreground" aria-hidden>
				{icon}
			</ItemMedia>
			<ItemContent>
				<ItemTitle>
					{title}
					{status}
				</ItemTitle>
				<ItemDescription>{description}</ItemDescription>
				{children}
			</ItemContent>
			{action !== undefined && <ItemActions>{action}</ItemActions>}
		</Item>
	);
}

function CapabilityLink({ link, children }: { link: ReactElement; children: string }) {
	return (
		<InlineLink render={link} tone="action" size="sm" className="group/capability min-h-6">
			{children}
			<ChevronRight
				className="size-3.5 shrink-0 motion-safe:transition-transform motion-safe:duration-150 motion-safe:ease-out motion-safe:group-hover/capability:translate-x-0.5 rtl:rotate-180 rtl:motion-safe:group-hover/capability:-translate-x-0.5"
				aria-hidden
			/>
		</InlineLink>
	);
}
