import { createContext, use } from "react";

/**
 * The members whose role change or removal is in flight. Cells read it from context instead of
 * the columns capturing it: `FlexRender` renders a cell as `createElement(columnDef.cell)`, so new
 * columns remount every cell. A confirmation dialog would then return focus to a detached trigger.
 */
export const PendingMembers = createContext<ReadonlySet<string> | undefined>(undefined);

/** A role change or a removal is in flight for this member. */
export function useMemberPending(accountId: string) {
	return use(PendingMembers)?.has(accountId) === true;
}
