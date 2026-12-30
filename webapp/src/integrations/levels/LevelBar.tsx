import type { ReactNode } from "react";

import {
	DetailDrawerHeader,
	type LevelStep,
} from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DrawerDescription, DrawerTitle } from "@/components/ui/drawer";

export interface LevelBarProps {
	/** True below the top level, where dismissing returns to the drawer behind. */
	nested?: boolean;
	/** Where the level sits, from `WorkLevelStack`. */
	path: LevelPath;
	/** The last crumb of the path: the item's number, or the part's short name. */
	current: string;
	/** The plain title. It names the drawer. The tool's own header shows it in the body, as the `h2`. */
	title: string;
	/** One plain line for a screen reader, such as the place and the state. */
	description?: string;
	/** Previous and next row of the list under the stack. */
	step?: LevelStep;
	/** The actions of the level, such as `LevelActions`. */
	actions?: ReactNode;
}

/**
 * The path row alone, for an item or a part. The tool's own header follows in the body, where the
 * title of every other level stands, so the frame adds no second title above it.
 */
export function LevelBar({
	nested,
	path,
	current,
	title,
	description,
	step,
	actions,
}: LevelBarProps) {
	return (
		<DetailDrawerHeader
			nested={nested}
			path={path}
			current={current}
			step={step}
			actions={actions}
			personal
			// With the body's own 4 px, the tool's header starts 8 px under the path, as a title does.
			className="pb-1"
		>
			<DrawerTitle render={<span />} data-agent-hidden className="sr-only">
				{title}
			</DrawerTitle>
			{description !== undefined && (
				<DrawerDescription data-agent-hidden className="sr-only">
					{description}
				</DrawerDescription>
			)}
		</DetailDrawerHeader>
	);
}
