import type { ComponentType } from "react";

import { CircleDashed, type LucideIcon } from "lucide-react";

import { hasText } from "@/lib/text";

import { PracticeGroupIcon } from "@/components/icons/concept-icons";

/**
 * Said under a table of colored group names: the color names the group and carries no rating. The
 * standings beside them have colors that carry meaning, so the group colors need saying apart.
 */
export const GROUP_COLORS_NOTE =
	"The colors of the group names only tell the groups apart. They are not a rating.";

export interface GroupVisual {
	Icon: LucideIcon;
	pill: string;
}

const SLATE_PILL = "bg-group-slate text-group-slate-foreground";

/** Not in `PILL`: it marks the absence of a group, not a colour a group can pick. */
export const UNASSIGNED_GROUP_VISUAL: GroupVisual = {
	Icon: CircleDashed,
	pill: "bg-muted text-muted-foreground",
};

// Tailwind requires complete class names in source to include them in the generated CSS.
export const PILL: Record<string, string> = {
	red: "bg-group-red text-group-red-foreground",
	orange: "bg-group-orange text-group-orange-foreground",
	amber: "bg-group-amber text-group-amber-foreground",
	yellow: "bg-group-yellow text-group-yellow-foreground",
	lime: "bg-group-lime text-group-lime-foreground",
	green: "bg-group-green text-group-green-foreground",
	emerald: "bg-group-emerald text-group-emerald-foreground",
	teal: "bg-group-teal text-group-teal-foreground",
	cyan: "bg-group-cyan text-group-cyan-foreground",
	sky: "bg-group-sky text-group-sky-foreground",
	blue: "bg-group-blue text-group-blue-foreground",
	indigo: "bg-group-indigo text-group-indigo-foreground",
	violet: "bg-group-violet text-group-violet-foreground",
	purple: "bg-group-purple text-group-purple-foreground",
	fuchsia: "bg-group-fuchsia text-group-fuchsia-foreground",
	pink: "bg-group-pink text-group-pink-foreground",
	rose: "bg-group-rose text-group-rose-foreground",
	slate: SLATE_PILL,
	gray: "bg-group-gray text-group-gray-foreground",
	zinc: "bg-group-zinc text-group-zinc-foreground",
	stone: "bg-group-stone text-group-stone-foreground",
};

export const COLOR_KEYS = Object.keys(PILL);

function pillFor(color?: string | null): string | undefined {
	return hasText(color) ? PILL[color] : undefined;
}

export function pillClasses(color?: string | null): string {
	return pillFor(color) ?? SLATE_PILL;
}

export const DEFAULT_GROUP_COLOR = "slate";

/**
 * A group's color on its icon or name alone, without the pill's ground: the pill's own text
 * classes, so the color has one home in `PILL`.
 */
export function groupInk(pill: string): string {
	return pill
		.split(" ")
		.filter((name) => !/(?:^|:)bg-/u.test(name))
		.join(" ");
}

/** A group as a mark inside or beside another name: its icon, and its color without a ground. */
export interface GroupMark {
	Icon: ComponentType<{ className?: string }>;
	ink: string;
}

export function groupMark({
	Icon,
	pill,
}: {
	Icon: ComponentType<{ className?: string }>;
	pill: string;
}): GroupMark {
	return { Icon, ink: groupInk(pill) };
}

/** A group as the developer surfaces draw it: the one group icon, in the group's color. */
export function getGroupVisual(_icon?: string | null, color?: string | null): GroupVisual {
	const pill = pillFor(color) ?? SLATE_PILL;
	return { Icon: PracticeGroupIcon, pill };
}
