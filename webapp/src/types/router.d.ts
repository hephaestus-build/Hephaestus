// Custom state carried on a history entry, readable back off `location.state`.
//
// Augmented through `@tanstack/react-router`, which re-exports the interface, rather than through
// `@tanstack/history`, where it is declared: the latter reaches this workspace only as a transitive
// dependency of the former, so naming it here is `TS2664: module cannot be found`.
import "@tanstack/react-router";

declare module "@tanstack/react-router" {
	interface HistoryState {
		autoGreeting?: boolean;
		/** Reply opens a thread at its composer. A link to the same URL opens it for reading. */
		replyInThread?: boolean;
		/** Stamped by {@link import("@/components/patterns/details/drawer/DetailStackLink").DetailStackLink} on the entry it pushes, so a dismiss knows it can go back rather than forward to a shorter URL. */
		detailPush?: boolean;
		/** With `detailPush`: how many levels at the top of the stack this visit pushed in a row, one entry each, see {@link import("@/components/patterns/details/drawer/detail-stack").pushedLevels}. */
		detailPushes?: number;
		/** The levels a run of steps across replaced, oldest first, as `kind:id`: see {@link import("@/integrations/levels/work-trail").workLevelSteps}. */
		workTrail?: string[];
		/** Marks a switch between Practice profile and Workspace practices. See {@link import("@/areas/reviews/practice-focus/practice-focus").focusSwitchHistory}. */
		focusSwitch?: boolean;
	}
}
