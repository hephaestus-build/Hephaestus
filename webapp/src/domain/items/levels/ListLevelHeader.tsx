import { CalendarIcon, ListIcon, MapPinIcon, UserRoundIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { WorkNoun } from "@/api/types.gen";
import type { LevelStep } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import type { Glyph } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";

import { counted, levelMark, levelMarkSkeleton } from "./level-mark";

export interface ListLevelHeaderProps {
	/** True below the top level, where dismissing returns to the level behind. */
	nested?: boolean;
	/** Where the level sits, from `WorkLevelStack`. */
	path: LevelPath;
	/** The mark that the reader pressed: a stage, a lane, a week, a release. */
	mark: Glyph;
	/** The query in words: "In review, older than 7 days". It is also the last crumb of the path. */
	title: string;
	/** How many rows the list holds, with the tool's noun for them. */
	count?: { value: number; noun: WorkNoun };
	/**
	 * The place that the list is narrowed to, or the person whose work it holds, with a link to its
	 * level. The other of the two is in the path.
	 */
	narrowedTo?: { kind: "structure" | "person"; name: string; link?: ReactElement };
	/** The time that the list covers, in words: "This week", "23 to 29 December". */
	period?: string;
	/** Previous and next mark of the picture under the stack. */
	step?: LevelStep;
	/** The actions of the level, such as `LevelActions`. */
	actions?: ReactNode;
	/** A small picture beside the title. It wraps below on a narrow level. */
	aside?: ReactElement;
	/** The list is on the way. The header keeps its shape. */
	loading?: boolean;
}

/** The work behind a number or a mark of a picture: the query in words, then how much, where and when. */
export function ListLevelHeader({
	nested,
	path,
	mark,
	title,
	count,
	narrowedTo,
	period,
	step,
	actions,
	aside,
	loading = false,
}: ListLevelHeaderProps) {
	return (
		<LevelHeader
			nested={nested}
			path={path}
			current={title}
			title={title}
			mark={loading ? levelMarkSkeleton() : levelMark(mark)}
			facts={
				loading
					? []
					: [
							count === undefined
								? undefined
								: {
										label: "Count",
										icon: ListIcon,
										value: counted(count.value, count.noun.one, count.noun.many),
									},
							narrowedTo === undefined
								? undefined
								: {
										label: narrowedTo.kind === "structure" ? "In" : "By",
										icon: narrowedTo.kind === "structure" ? MapPinIcon : UserRoundIcon,
										value: (
											<InlineLink tone="muted" render={narrowedTo.link}>
												<bdi>{narrowedTo.name}</bdi>
											</InlineLink>
										),
									},
							period === undefined
								? undefined
								: { label: "Period", icon: CalendarIcon, value: period },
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
