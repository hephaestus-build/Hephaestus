import { isRecord } from "@/lib/is-record";

/** React's tag of a `Suspense` fiber (`SuspenseComponent` in `ReactWorkTags`). */
const SUSPENSE_COMPONENT = 13;

/** Whether a mounted `Suspense` below `fiber`, or beside it, shows its fallback. */
function showsFallback(fiber: unknown): boolean {
	for (let node = fiber; isRecord(node); node = node.sibling) {
		// A `Suspense` has state only while its fallback stands in for its content.
		if (
			(node.tag === SUSPENSE_COMPONENT && node.memoizedState !== null) ||
			showsFallback(node.child)
		) {
			return true;
		}
	}
	return false;
}

/**
 * Whether a part of the page still waits for its code. A fallback of `null` leaves no mark in the
 * document, and React has no public API for it. So this reads the tree that React keeps on the
 * container of each root. `pending-suspense.test.tsx` fails when an upgrade of React changes that.
 */
export function hasPendingSuspense(): boolean {
	return [...document.body.children].some((container) => {
		const key = Object.keys(container).find((each) => each.startsWith("__reactContainer$"));
		const root: unknown = key === undefined ? undefined : Reflect.get(container, key);
		// The container keeps the first fiber of the root. The root itself knows the current one.
		return (
			isRecord(root) &&
			isRecord(root.stateNode) &&
			isRecord(root.stateNode.current) &&
			showsFallback(root.stateNode.current.child)
		);
	});
}
