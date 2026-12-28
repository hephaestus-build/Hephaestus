import { RotateCcwIcon } from "lucide-react";
import { createContext, type ReactNode, use, useId } from "react";
import { createPortal } from "react-dom";

import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { rendersContent } from "@/lib/react-node";

/** The place under the page's header, and the tracked record the layout shows in it. */
interface GlobalScopeTarget {
	/** The element under the header; `null` until it is mounted. */
	element: HTMLElement | null;
	/** The tracked record (`ReviewSelectionBar`), shown after the scope's controls. */
	selection: ReactNode;
	/** Says that other lists keep the scope too. Without one, the scope belongs to this list alone. */
	label?: string;
}

const GlobalScopeContext = createContext<GlobalScopeTarget | undefined>(undefined);

export interface GlobalScopeSlotProps extends GlobalScopeTarget {
	children: ReactNode;
}

/**
 * Gives every list under it the place below the header, where `GlobalScopeRow` draws the scope. The
 * layout owns the place and the tracked record; the tab owns the scope's controls, which need its
 * own sources and names.
 */
export function GlobalScopeSlot({ element, selection, label, children }: GlobalScopeSlotProps) {
	return <GlobalScopeContext value={{ element, selection, label }}>{children}</GlobalScopeContext>;
}

export interface GlobalScopeRowProps {
	controls: ReactNode;
	/** Present while a filter or the time order can be cleared. */
	onClear: (() => void) | undefined;
	/** The scope's pills: values folded below `sm`, the record filtered to, and the parts not applied. */
	pills: ReactNode;
	/** True when the row has nothing to show unless a record is tracked: no control and no value. */
	empty?: boolean;
}

/**
 * The narrowing that the lists share, in one row above them: the scope, "Clear scope" and the
 * tracked record. Its label says so, so the reader does not read it as a filter of this list alone.
 * Outside a `GlobalScopeSlot`, as in a story of one tab, the row is drawn in place.
 */
export function GlobalScopeRow({ controls, pills, onClear, empty = false }: GlobalScopeRowProps) {
	const id = useId();
	const clearRef = useFocusOnLeave(id);
	const target = use(GlobalScopeContext);
	const selection = target?.selection;
	const label = target?.label;
	if (empty && !rendersContent(selection)) {
		return null;
	}
	const row = (
		<div id={id} role="group" aria-label={label ?? "Scope"} tabIndex={-1} className="space-y-2">
			{/* Chips wrap side by side at every width: a phone fits two or three to a line. */}
			<div className="flex flex-wrap items-center gap-2">
				{label !== undefined && (
					<span className="basis-full text-xs font-medium text-muted-foreground sm:basis-auto">
						{label}
					</span>
				)}
				{controls}
				{onClear && (
					<Button ref={clearRef} variant="ghost" onClick={onClear}>
						<RotateCcwIcon aria-hidden data-icon="inline-start" />
						Clear scope
					</Button>
				)}
				{selection}
			</div>
			<div className="flex flex-wrap gap-2 empty:hidden">{pills}</div>
		</div>
	);
	if (target === undefined) {
		return row;
	}
	// The place mounts in the same commit as the tab, so the row follows it before the first paint.
	return target.element === null ? null : createPortal(row, target.element);
}
