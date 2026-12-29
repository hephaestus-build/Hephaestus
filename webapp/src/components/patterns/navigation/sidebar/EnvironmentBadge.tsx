import { Link } from "@tanstack/react-router";

import { cn } from "cn";
import { Badge } from "@/components/ui/badge";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { FOCUS_RING } from "@/components/ui/focus";
import { HoverCard, HoverCardContent, HoverCardTrigger } from "@/components/ui/hover-card";
import type { RunningBuild } from "@/lib/running-build";
import { hasText } from "@/lib/text";

export interface EnvironmentBadgeProps {
	/** The name of a deployment that is not production, such as "Staging". */
	name: string;
	build: RunningBuild;
}

/**
 * Tells a server apart from production. It leads to About, which has the same facts for a person
 * without a pointer. Hover and keyboard focus show them in place.
 */
export function EnvironmentBadge({ name, build }: EnvironmentBadgeProps) {
	const { version, branch, commit } = build;
	return (
		<HoverCard>
			<HoverCardTrigger
				render={
					<Link
						to="/about"
						aria-label={`${name}, about this server`}
						className={cn("flex h-8 min-w-0 items-center rounded-md max-md:h-11", FOCUS_RING)}
					/>
				}
			>
				<Badge variant="warning" className="min-w-0 shrink">
					<span className="truncate">{name}</span>
				</Badge>
			</HoverCardTrigger>
			<HoverCardContent align="start" className="space-y-1.5">
				<p className="font-medium">{name}</p>
				<DescriptionList variant="compact" size="sm">
					<DescriptionListRow label="Version">{version}</DescriptionListRow>
					{hasText(branch) && <DescriptionListRow label="Branch">{branch}</DescriptionListRow>}
					{hasText(commit) && (
						<DescriptionListRow label="Commit">
							<span className="font-mono">{commit.slice(0, 7)}</span>
						</DescriptionListRow>
					)}
				</DescriptionList>
			</HoverCardContent>
		</HoverCard>
	);
}
