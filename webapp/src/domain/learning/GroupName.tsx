import type { ComponentType } from "react";

import { cn } from "cn";
import { hasText } from "@/lib/text";

import { groupInk } from "./group-visuals";

export interface GroupNameProps {
	name: string;
	icon: ComponentType<{ className?: string }>;
	/** The group's pill classes from `getGroupVisual`; without them the name is muted grey. */
	pill?: string;
	className?: string;
}

/**
 * The name of a practice group in running layout: its icon, then its name, both in the color of the group.
 *
 * **Use it** where a row, a card or a header names a practice group in words.
 * **Not for** the square mark alone: use `GroupPill`. Not for a practice with its group: use `PracticeInGroup`.
 *
 * Only the color of the pill carries over: this is a name, not a badge.
 */
export function GroupName({ name, icon: Icon, pill, className }: GroupNameProps) {
	return (
		<span
			className={cn(
				"inline-flex items-center gap-1.5 font-medium",
				hasText(pill) ? groupInk(pill) : "text-muted-foreground",
				className,
			)}
		>
			<Icon className="size-3.5 shrink-0" aria-hidden />
			{name}
		</span>
	);
}
