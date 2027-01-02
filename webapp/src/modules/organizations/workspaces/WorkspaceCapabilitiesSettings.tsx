import { Link } from "@tanstack/react-router";
import { CheckIcon, MinusIcon } from "lucide-react";
import type { ReactNode } from "react";
import { ConversationIcon, ReviewIcon, WorkIcon } from "@/components/icons/concept-icons";
import { Section } from "@/components/patterns/page/Section";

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
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { SettingsRowLink } from "./SettingsRowLink";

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
								{PAGE_LABELS.members}
							</InlineLink>
							, and teams and groups in{" "}
							<InlineLink
								tone="prose"
								render={<Link to="/w/$workspaceSlug/people" params={{ workspaceSlug }} />}
							>
								{PAGE_LABELS.teams}
							</InlineLink>
							.
						</div>
						<div>
							Show hidden nonmembers again in{" "}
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
						<SettingsRowLink
							link={
								<Link to="/w/$workspaceSlug/admin/practices/review" params={{ workspaceSlug }} />
							}
						>
							Review settings
						</SettingsRowLink>
					}
				/>
				<Capability
					icon={<ConversationIcon />}
					title="Ask Hephaestus"
					description="Set up a conversation model so members can ask Hephaestus for help. Each member’s AI choice still applies."
					action={
						<SettingsRowLink
							link={<Link to="/w/$workspaceSlug/admin/models" params={{ workspaceSlug }} />}
						>
							AI models
						</SettingsRowLink>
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
			<ItemContent measure="sentence">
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
