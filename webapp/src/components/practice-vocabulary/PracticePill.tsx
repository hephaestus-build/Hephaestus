import { cn } from "cn";
import { Badge } from "@/components/ui/badge";
import { HIT_AREA_24 } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";

import { PracticeIcon } from "@/components/icons/concept-icons";
import type { GroupMark } from "./group-visuals";

/** The practice icon's ink where the surface does not know the group: neutral, not a group's color. */
const NO_GROUP_INK = "text-muted-foreground";

export interface PracticePillProps {
	name: string;
	/** Opens the practice's level; without it the name is a word. */
	onOpen?: () => void;
	/**
	 * The practice's group, whose color the practice icon before the name takes. Left out where the
	 * surface does not know the group: the icon then stays, in the muted ink, so every practice
	 * carries the same level mark.
	 */
	group?: GroupMark;
	className?: string;
}

/**
 * A practice named in a row: the gray pill with the practice icon before the name.
 *
 * **Use it** in a table, a list and the head of a card, so a practice looks the same in each place. In a line of running text, use `PracticeTextPill`. As the heading of its level, use `PracticeTitle`.
 * **Not for** a practice group: use `GroupName` or `GroupPill`. Not for a practice with its group: use `PracticeInGroup`.
 *
 * The icon takes the color of the group where the group is known, and the muted ink where it is not.
 * With `onOpen`, the name opens the practice and a keyboard reaches it. A long name is cut with an ellipsis.
 */
export function PracticePill({ name, onOpen, group, className }: PracticePillProps) {
	return (
		<Badge
			variant="secondary"
			size="lg"
			data-practice-pill=""
			className={cn("max-w-full min-w-0 whitespace-nowrap", className)}
		>
			<PracticeIcon aria-hidden className={group?.ink ?? NO_GROUP_INK} />
			<InlineLink
				onClick={onOpen}
				className={cn("inline-flex max-w-full min-w-0", onOpen && HIT_AREA_24)}
			>
				<span className="truncate">{name}</span>
			</InlineLink>
		</Badge>
	);
}

/**
 * A practice in a line of running text: the plain gray pill with the
 * practice icon in the muted ink, as no group is known here, so every practice carries the same
 * level mark. A button when there is somewhere to open it, so the name is the control and a
 * keyboard reaches it.
 */
export function PracticeTextPill({ name, onOpen, className }: Omit<PracticePillProps, "group">) {
	return (
		<Badge
			variant="secondary"
			render={onOpen ? <button type="button" onClick={onOpen} /> : undefined}
			className={cn("max-w-full", onOpen && [HIT_AREA_24, "cursor-pointer"], className)}
		>
			<PracticeIcon aria-hidden className={NO_GROUP_INK} />
			<span className="truncate">{name}</span>
		</Badge>
	);
}

/**
 * A practice's name as its level's heading: the practice icon in the group's color where the group is
 * known, then the words, on the page's ground, as a group's level is headed. It flows as text, so a
 * long name wraps inside the header's three-line limit. The full name is its `title`, as the limit
 * can cut it short.
 */
export function PracticeTitle({ name, group }: Pick<PracticePillProps, "name" | "group">) {
	return (
		<span title={name}>
			<PracticeIcon
				aria-hidden
				className={cn("mr-2 inline-block size-6 align-[-0.2em]", group?.ink ?? NO_GROUP_INK)}
			/>
			{name}
		</span>
	);
}
