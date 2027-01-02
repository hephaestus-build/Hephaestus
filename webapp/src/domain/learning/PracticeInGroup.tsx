import type { ComponentType } from "react";

import { cn } from "cn";

import type { GroupMark } from "./group-visuals";
import { GroupName } from "./GroupName";
import { PracticePill } from "./PracticePill";

export interface PracticeInGroupProps {
	practiceName: string;
	/** The group's icon and color inside the practice's pill; without it the pill holds the name alone. */
	practiceGroup?: GroupMark;
	/** Opens the practice; without it the pill is plain. */
	onOpenPractice?: () => void;
	groupName: string;
	groupIcon: ComponentType<{ className?: string }>;
	/** The group's pill classes from `getGroupVisual`; without them the group's name is muted. */
	groupPill?: string;
	onOpenGroup?: () => void;
	className?: string;
}

/**
 * "Practice in group": the pill of a practice, then its practice group with its icon, on one line.
 *
 * **Use it** in the head of a feedback card and in each row that names a practice with its group.
 * **Not for** a practice alone: use `PracticePill`. Not for a group alone: use `GroupName`.
 *
 * With `onOpenPractice` and `onOpenGroup`, each name opens its own level.
 */
export function PracticeInGroup({
	practiceName,
	practiceGroup,
	onOpenPractice,
	groupName,
	groupIcon,
	groupPill,
	onOpenGroup,
	className,
}: PracticeInGroupProps) {
	return (
		<div className={cn("flex flex-wrap items-center gap-3 text-sm", className)}>
			<PracticePill name={practiceName} ink={practiceGroup?.ink} onOpen={onOpenPractice} />
			{/* "in" moves with the group, so a wrap never leaves it at the end of the line. */}
			<span className="inline-flex max-w-full min-w-0 items-center gap-3">
				<span className="text-muted-foreground">in</span>
				<GroupName name={groupName} icon={groupIcon} pill={groupPill} onOpen={onOpenGroup} />
			</span>
		</div>
	);
}
