import { HistoryIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { PracticeIcon } from "@/components/icons/concept-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import type { LevelStep } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import type { Glyph } from "@/components/patterns/status/status-def";
import type { GroupMark } from "@/components/practice-vocabulary/group-visuals";
import { InlineLink } from "@/components/ui/inline-link";

import { levelMark, levelMarkSkeleton } from "./level-mark";

export interface ResultLevelHeaderProps {
	/** True below the top level, where dismissing returns to the level behind. */
	nested?: boolean;
	/** Where the level sits, from `WorkLevelStack`. */
	path: LevelPath;
	/** The name of the practice. */
	practice: string;
	/** The practice's group, whose color the practice icon takes. */
	group?: GroupMark;
	/** The result in the words of the review vocabulary, as its badge. */
	state?: ReactNode;
	/** The work that the result is about, with its tool's icon and a link to its level. */
	item?: { label: string; icon: Glyph; link?: ReactElement };
	/** When Hephaestus recorded the result. */
	when?: Date;
	/** Previous and next result of the list under the stack. */
	step?: LevelStep;
	/** The actions of the level, such as `LevelActions`. */
	actions?: ReactNode;
	/** A small picture beside the name. It wraps below on a narrow level. */
	aside?: ReactElement;
	/** The result is on the way. The header keeps its shape. */
	loading?: boolean;
}

/**
 * What Hephaestus found about a whole piece of work: the practice and the result, then the work
 * and the time. A result about one place in the work has no level: its part shows it.
 */
export function ResultLevelHeader({
	nested,
	path,
	practice,
	group,
	state,
	item,
	when,
	step,
	actions,
	aside,
	loading = false,
}: ResultLevelHeaderProps) {
	return (
		<LevelHeader
			nested={nested}
			path={path}
			current="Review result"
			title={practice}
			mark={loading ? levelMarkSkeleton() : levelMark(PracticeIcon, group?.ink)}
			chips={loading ? undefined : state}
			facts={
				loading
					? []
					: [
							item === undefined
								? undefined
								: {
										label: "Work",
										icon: item.icon,
										value: (
											<InlineLink tone="muted" render={item.link}>
												<bdi>{item.label}</bdi>
											</InlineLink>
										),
									},
							when === undefined
								? undefined
								: { label: "Recorded", icon: HistoryIcon, value: <RelativeTime value={when} /> },
						]
			}
			step={step}
			actions={actions}
			aside={aside}
			personal
			loading={loading}
		/>
	);
}
