import { XIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";

import { Button } from "@/components/ui/button";

import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

export interface FilterToolbarProps {
	children: ReactNode;
	hasFilter: boolean;
	onReset: () => void;
	actions?: ReactElement | undefined;
}

/**
 * The row of a page's filters, with Clear while a filter applies.
 *
 * **Use it** above a list or a table when Clear must remove several filters at once.
 * **Not for** one search field alone: use `SearchInput`, which has its own clear button.
 *
 * Clear leaves with the last filter, so focus goes to the toolbar itself and the next Tab goes on from there.
 * `actions` stand at the end of the row, for what is not a filter, such as Columns.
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
					<XIcon aria-hidden data-icon="inline-start" />
					Clear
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
