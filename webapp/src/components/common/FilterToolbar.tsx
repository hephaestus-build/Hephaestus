import { XIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";

import { Button } from "@/components/ui/button";

import { useFocusOnLeave } from "./use-focus-on-leave";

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
			className="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center"
		>
			{children}
			{hasFilter && (
				<Button ref={resetRef} variant="ghost" size="sm" className="h-8" onClick={onReset}>
					Reset
					<XIcon aria-hidden data-icon="inline-end" />
				</Button>
			)}
			{actions !== undefined && (
				<div className="flex flex-wrap items-center gap-2 sm:ml-auto">{actions}</div>
			)}
		</div>
	);
}
