import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "cn";
import { hasText } from "@/lib/text";

import { getGroupVisual, UNASSIGNED_GROUP_VISUAL } from "./group-visuals";

const groupPillVariants = cva("flex shrink-0 items-center justify-center", {
	variants: {
		size: {
			sm: "size-4 rounded-sm [&_svg]:size-2.5",
			md: "size-8 rounded-md [&_svg]:size-4",
			lg: "size-9 rounded-md [&_svg]:size-4",
		},
	},
	defaultVariants: { size: "md" },
});

export interface GroupPillProps extends VariantProps<typeof groupPillVariants> {
	slug?: string | null;
	name?: string | null;
	icon?: string | null;
	color?: string | null;
	srLabel?: boolean;
	className?: string;
}

/**
 * The square mark of a practice group: its icon on its color.
 *
 * **Use it** before the title of a group, and in a tight row where the name is already beside it.
 * **Not for** the name: use `GroupName`. Not for a practice: use `PracticePill`.
 *
 * A practice with no group has the neutral Unassigned mark. The mark is decoration beside a visible name.
 * Set `srLabel` where it stands alone, so that it has a name.
 */
export function GroupPill({
	slug,
	name,
	icon,
	color,
	srLabel = false,
	size,
	className,
}: GroupPillProps) {
	const { Icon, pill } = hasText(slug) ? getGroupVisual(icon, color) : UNASSIGNED_GROUP_VISUAL;
	const label = name ?? "Unassigned";

	return (
		<span
			className={cn(groupPillVariants({ size }), pill, className)}
			aria-hidden={srLabel ? undefined : true}
			title={srLabel ? label : undefined}
		>
			<Icon aria-hidden />
			{srLabel && <span className="sr-only">{label}</span>}
		</span>
	);
}
