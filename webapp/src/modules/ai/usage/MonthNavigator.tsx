import { ChevronLeft, ChevronRight } from "lucide-react";
import { type ComponentProps, type ReactElement, useId } from "react";

import { Button, buttonVariants } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { addMonths, formatMonthLabel } from "./usage-utils";

export interface MonthNavigatorProps {
	month: string;
	canGoNext: boolean;
	renderMonthLink: (month: string, props: ComponentProps<"a">) => ReactElement;
}

export function MonthNavigator({ month, canGoNext, renderMonthLink }: MonthNavigatorProps) {
	const label = formatMonthLabel(month);
	const nextMonth = addMonths(month, 1);
	const previousId = useId();
	const focusPrevious = useFocusOnLeave(previousId);

	return (
		<div className="flex items-center gap-1">
			{renderMonthLink(addMonths(month, -1), {
				id: previousId,
				"aria-label": "Previous month",
				className: buttonVariants({ variant: "outline", size: "icon-sm" }),
				children: <ChevronLeft />,
			})}
			<span className="w-32 text-center text-sm font-medium tabular-nums">{label}</span>
			{canGoNext ? (
				renderMonthLink(nextMonth, {
					"aria-label": "Next month",
					className: buttonVariants({ variant: "outline", size: "icon-sm" }),
					children: <ChevronRight />,
					ref: focusPrevious,
				})
			) : (
				<Button variant="outline" size="icon-sm" aria-label="Next month" disabled>
					<ChevronRight />
				</Button>
			)}
		</div>
	);
}
