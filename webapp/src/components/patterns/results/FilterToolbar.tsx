import { RotateCcwIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";

import { Button } from "@/components/ui/button";

import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

export interface FilterToolbarProps {
	children: ReactNode;
	hasFilter: boolean;
	onReset: () => void;
	actions?: ReactElement | undefined;
}

/**
 * A page's filters, with Reset while one applies. Reset leaves with the last filter, so focus goes to
 * the toolbar itself: the next Tab goes on from there.
 */
export function FilterToolbar({ children, hasFilter, onReset, actions }: FilterToolbarProps) {
	const id = useId();
	const resetRef = useFocusOnLeave(id);
	return (
		<div
			id={id}
			role="group"
			aria-label="Filters"
			tabIndex={-1}
			className="flex min-w-0 flex-wrap items-center gap-2"
		>
			{children}
			{hasFilter && (
				<Button ref={resetRef} variant="ghost" onClick={onReset}>
					<RotateCcwIcon aria-hidden data-icon="inline-start" />
					Reset
				</Button>
			)}
			{actions !== undefined && (
				<div className="flex basis-full flex-wrap items-center gap-2 empty:hidden sm:ms-auto sm:basis-auto">
					{actions}
				</div>
			)}
		</div>
	);
}
