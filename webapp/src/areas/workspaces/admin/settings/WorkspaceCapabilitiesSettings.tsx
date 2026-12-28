import { Link } from "@tanstack/react-router";
import {
	Activity,
	ChevronRight,
	Compass,
	MessagesSquare,
	CheckIcon,
	MinusIcon,
} from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import { Section } from "@/components/patterns/page/Section";
import type { StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { integrationDetail } from "@/lib/provider/integration-details";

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
	provider?: string;
	/** Whether practice reviews run here; the switch itself lives with the review settings. */
	practicesEnabled: boolean;
}

const CAPABILITY_STATUS = {
	AVAILABLE: {
		label: "Always on",
		icon: Activity,
		badgeVariant: "secondary",
		description: "Members can see their own work and work across the workspace.",
	},
	ENABLED: {
		label: "On",
		icon: CheckIcon,
		badgeVariant: "success",
		description: "Hephaestus checks work against your workspace’s practices.",
	},
	DISABLED: {
		label: "Off",
		icon: MinusIcon,
		badgeVariant: "secondary",
		description: "Choose practices and set up a review model before you turn on reviews.",
	},
} satisfies Record<string, StatusDef>;

/**
 * Where each capability of the workspace is decided. Nothing here is a switch: a second copy of a
 * control that lives on its own settings page would be a second place to disagree with it.
 */
export function WorkspaceCapabilitiesSettings({
	workspaceSlug,
	provider,
	practicesEnabled,
}: WorkspaceCapabilitiesSettingsProps) {
	const reviews = practicesEnabled ? CAPABILITY_STATUS.ENABLED : CAPABILITY_STATUS.DISABLED;
	const service = integrationDetail(provider);
	const activity = (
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
			{PAGE_LABELS["workspace-activity"]}
		</InlineLink>
	);
	return (
		<Section size="lg" title="Capabilities">
			<ItemGroup variant="outline" render={<ul />}>
				<Capability
					icon={<Activity />}
					title="Activity"
					status={<StatusBadge def={CAPABILITY_STATUS.AVAILABLE} />}
					description={CAPABILITY_STATUS.AVAILABLE.description}
				>
					{service.repositorySettings === true ? (
						<div className="mt-1 grid gap-2 text-sm text-muted-foreground">
							<div>
								Show or hide members in{" "}
								<InlineLink
									tone="prose"
									render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
								>
									{PAGE_LABELS.members}
								</InlineLink>
								, and teams or {service.resource.many} in{" "}
								<InlineLink
									tone="prose"
									render={<Link to="/w/$workspaceSlug/admin/teams" params={{ workspaceSlug }} />}
								>
									{PAGE_LABELS["team-setup"]}
								</InlineLink>
								.
							</div>
							<div>
								Hide nonmembers in {activity}. Show them again in{" "}
								<InlineLink
									tone="prose"
									render={
										<Link
											to="/w/$workspaceSlug/settings"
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
					) : (
						activity
					)}
				</Capability>
				<Capability
					icon={<Compass />}
					title="Practice reviews"
					status={<StatusBadge def={reviews} />}
					description={reviews.description}
					action={
						<CapabilityLink
							link={
								<Link to="/w/$workspaceSlug/admin/practices/review" params={{ workspaceSlug }} />
							}
						>
							{PAGE_LABELS["review-settings"]}
						</CapabilityLink>
					}
				/>
				<Capability
					icon={<MessagesSquare />}
					title="Ask Hephaestus"
					description="Set up a conversation model so members can ask Hephaestus for help. Each member’s AI choice still applies."
					action={
						<CapabilityLink
							link={
								<Link
									to="/w/$workspaceSlug/models"
									params={{ workspaceSlug }}
									search={{ purpose: "CONVERSATION" }}
								/>
							}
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
