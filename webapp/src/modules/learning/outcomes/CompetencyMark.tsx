import { cn } from "cn";

import { pillClasses } from "@/domain/learning/group-visuals";

import { pickedGroupIcon } from "./competency-icons";

export interface CompetencyMarkProps {
	icon: string | null;
	color: string | null;
}

/** The icon and the color of a competency. It is decoration beside the name. */
export function CompetencyMark({ icon, color }: CompetencyMarkProps) {
	const Icon = pickedGroupIcon(icon);
	return (
		<span
			aria-hidden
			className={cn(
				"flex size-8 shrink-0 items-center justify-center rounded-md [&_svg]:size-4",
				pillClasses(color),
			)}
		>
			<Icon />
		</span>
	);
}
