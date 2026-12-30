import type { ReactElement } from "react";

import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { refText } from "@/integrations/items/ladder";
import { type PersonIdentity, personAccount } from "@/integrations/levels/person-header-parts";
import { PersonLevelHeader } from "@/integrations/levels/PersonLevelHeader";
import { isVisibleReference } from "@/lib/item-reference";

import type { ActivityPersonIdentity } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import { ActivityEmpty, type ActivityAbsence } from "./ActivityEmpty";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { PersonActivitySections, type ActivityRepositoryState } from "./PersonActivitySections";

export interface PersonActivityLevelProps {
	nested?: boolean;
	path: LevelPath;
	userId?: number;
	/** The person as the people list carries them; no profile is shown until it arrives. */
	user?: ActivityPersonIdentity;
	identityLoading?: boolean;
	/** The period has no matching person, or the route cannot identify them. */
	absent?: ActivityAbsence;
	scope?: string;
	period: ActivityPeriod;
	summary: ReactElement;
	repositories?: ActivityRepositoryState;
	workLog: ActivityWorkLogState;
	/** An admin's way to count the account as automation or as a person, where they may. */
	automationAction?: ReactElement;
	/** An admin's way to leave the person out of the activity pages, where they may. */
	hideAction?: ReactElement;
}

function identityOf(user: ActivityPersonIdentity | undefined): PersonIdentity {
	if (user === undefined) {
		return { name: "Person", accounts: [] };
	}
	const { reference, login } = user;
	if (!isVisibleReference(reference)) {
		return { name: "Person unavailable", accounts: [] };
	}
	return {
		name: refText(reference, "named"),
		avatarUrl: reference.avatarUrl,
		accounts: [personAccount(reference, login)],
	};
}

/**
 * One person's activity over workspace activity: their tiles, repositories and timeline in the
 * page's period and scope. Their provider profile is one link away.
 */
export function PersonActivityLevel({
	nested,
	path,
	userId,
	user,
	identityLoading,
	absent = false,
	scope,
	period,
	summary,
	repositories,
	workLog,
	automationAction,
	hideAction,
}: PersonActivityLevelProps) {
	return (
		<>
			<PersonLevelHeader
				nested={nested}
				path={path}
				loading={identityLoading}
				{...identityOf(user)}
			/>
			<DrawerBody className="flex flex-col gap-8 pt-2">
				{scope !== undefined && <p className="text-sm text-muted-foreground">{scope}</p>}
				{absent === false ? (
					<PersonActivitySections
						level={3}
						period={period}
						summary={summary}
						repositories={repositories}
						workLog={workLog}
						subject={{ people: "one", userId }}
					/>
				) : (
					<ActivityEmpty absent={absent} />
				)}
			</DrawerBody>
			{(automationAction ?? hideAction) && (
				<DrawerFooter>
					{automationAction}
					{hideAction}
				</DrawerFooter>
			)}
		</>
	);
}
