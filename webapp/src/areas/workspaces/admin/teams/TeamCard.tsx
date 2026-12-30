import { Eye, EyeOff, Users } from "lucide-react";
import type { ReactNode } from "react";
import { ItemReference, useRefScope } from "@/integrations/items/ItemReference";
import { describeText } from "@/integrations/items/ladder";
import { RefGroup } from "@/integrations/items/RefGroup";
import { isAvailableReference } from "@/lib/item-reference";

import { cn } from "cn";
import type { TeamInfo } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader } from "@/components/ui/card";

export interface TeamCardProps {
	team: TeamInfo;
	headingLevel?: 2 | 3 | 4 | 5 | 6;
	visibilityPending?: boolean;
	onToggleVisibility: (hidden: boolean) => void;
	children?: ReactNode;
}

export function TeamCard({
	team,
	headingLevel = 2,
	visibilityPending,
	onToggleVisibility,
	children,
}: TeamCardProps) {
	const memberCount = team.members.length;
	const scope = useRefScope();
	const name = describeText(team.reference, "placed", undefined, scope);
	const Heading = `h${headingLevel}` as const;

	return (
		<Card variant={team.hidden ? "muted" : "default"} className="flex flex-col">
			<CardHeader className="pb-4">
				<div className="flex flex-wrap items-start justify-between gap-2">
					<div className="min-w-0 flex-1">
						<div className="flex min-w-0 items-center gap-2">
							<Heading
								className={cn(
									"min-w-0 text-lg font-semibold",
									team.hidden ? "text-muted-foreground" : "",
								)}
							>
								<ItemReference to={team.reference} level="named" />
							</Heading>
							{isAvailableReference(team.reference) && team.hidden && (
								<span className="rounded bg-muted px-1.5 py-0.5 text-xs tracking-wide text-muted-foreground uppercase">
									Hidden
								</span>
							)}
						</div>
						{isAvailableReference(team.reference) && (
							<div className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground sm:gap-4">
								<span className="flex items-center gap-1">
									<Users className="h-3 w-3" /> {memberCount}{" "}
									{memberCount === 1 ? "member" : "members"}
								</span>
								{team.repositories.length > 0 && (
									<span>
										<RefGroup
											items={team.repositories.map((repo) => repo.reference)}
											variant="count"
										/>
									</span>
								)}
							</div>
						)}
					</div>
					{isAvailableReference(team.reference) && (
						<div className="flex items-center gap-1">
							<Button
								variant="ghost"
								size="icon"
								pending={visibilityPending}
								aria-busy={visibilityPending}
								data-agent-confirm={`Hides or shows ${name} in workspace activity.`}
								onClick={() => onToggleVisibility(!team.hidden)}
								title={
									team.hidden
										? `Show ${name} in workspace activity`
										: `Hide ${name} from workspace activity`
								}
							>
								{team.hidden ? <EyeOff /> : <Eye />}
							</Button>
						</div>
					)}
				</div>
			</CardHeader>
			<CardContent>{children}</CardContent>
		</Card>
	);
}

export default TeamCard;
