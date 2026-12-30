import type { ReactElement } from "react";

import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";

import type { ActivityPersonIdentity } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import { ActivityEmpty, type ActivityAbsence } from "./ActivityEmpty";
import type { ActivityWorkLogState } from "./ActivityWorkLog";
import { PersonActivityHeader } from "./PersonActivityHeader";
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
			<PersonActivityHeader
				nested={nested}
				path={path}
				person={user}
				loading={identityLoading}
				scope={scope}
			/>
			<DrawerBody className="flex flex-col gap-8 pt-2">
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
