import { stageChanges } from "@ui-sdk/react/history";
import { elementOf } from "@ui-sdk/react/observe";

import { PAGE_TOOL_KEYS, pageBridge } from "./bridge";

export type PageToolKey = (typeof PAGE_TOOL_KEYS)[number];

/** The page and workspace where a page snapshot was taken, or where the person is now. */
export interface PagePlace {
	/** The page's path, such as `/w/acme/practice-profile`. */
	path: string;
	/** The workspace that the app shows, which a global page such as User settings keeps. */
	workspaceSlug: string | undefined;
}

/** One value of a page proposal: a ref from the snapshot, the state key and the value to put there. */
export interface ProposedValue {
	ref: string;
	key: string;
	value: unknown;
}

/** What Hephaestus proposes for the page that a question carried (ADR 0170 decision 5). */
export interface PageProposal {
	place: PagePlace;
	values: readonly ProposedValue[];
}

/** A value that went on its control, with what the control held before. */
export interface StagedValue {
	ref: string;
	key: PageToolKey;
	/** The control's name, as the page shows it. */
	label?: string;
	before: unknown;
	value: unknown;
}

export type AppliedProposal =
	/** The person is on another page or in another workspace now, so nothing went on the page. */
	| { status: "moved-on" }
	| {
			status: "applied";
			staged: readonly StagedValue[];
			/**
			 * The values that did not go on: a ref that is not on the page, a secret field, a step that
			 * `allowPageStep` refuses, or one that the control cannot take.
			 */
			skipped: readonly ProposedValue[];
	  };

function isPageToolKey(key: string): key is PageToolKey {
	return PAGE_TOOL_KEYS.some((each) => each === key);
}

/** What UI SDK reads for a filled password, card or one-time-code field, and for one inside `data-agent-secret`. */
const REDACTED = "[redacted]";

/** The field types and autocomplete tokens that UI SDK treats as secret, as its registry tests them. */
const SECRET_FIELD = /\b(?:password|current-password|new-password|one-time-code|cc-[a-z-]+)\b/iu;

/**
 * Whether UI SDK treats the control as secret. Its snapshot redacts only a filled value, and never
 * `open`, so an empty password or a secret section reads as an ordinary control there. Its history
 * still marks every change on it as redacted, so **Revert** could not put such a change back.
 */
function isSecretControl(ref: string): boolean {
	const control = elementOf(ref);
	if (control.closest("[data-agent-secret]") !== null) {
		return true;
	}
	return [control, ...control.querySelectorAll("input, select, textarea")].some((field) =>
		[field.getAttribute("type"), field.getAttribute("autocomplete")].some(
			(token) => token !== null && SECRET_FIELD.test(token),
		),
	);
}

function samePlace(a: PagePlace, b: PagePlace): boolean {
	return a.path === b.path && a.workspaceSlug === b.workspaceSlug;
}

/**
 * Stages a proposal's values on the real controls, through the one `allow`, and records them in the
 * page's history as the page tools' own (ADR 0170 decisions 5 and 8). Nothing saves: the person
 * presses the control that saves, or **Revert**.
 *
 * It applies only on the page and in the workspace of the proposal's snapshot, and reads `here`
 * again after it loads the bridge, because the person can move on meanwhile and a control that
 * remounts keeps its ref. A ref must name a component that is on the page now: `stageChanges` also
 * takes a label, and a label is page text. A secret control is never staged: **Revert** could not put
 * it back.
 */
export async function applyPageProposal(
	proposal: PageProposal,
	here: () => PagePlace,
): Promise<AppliedProposal> {
	if (!samePlace(proposal.place, here())) {
		return { status: "moved-on" };
	}
	const { agent } = await pageBridge();
	if (!samePlace(proposal.place, here())) {
		return { status: "moved-on" };
	}
	const onPage = new Map(
		agent
			.snapshot()
			.filter(
				(entry) =>
					// Drops every entry with no action: the trailing "more" and "closed" placeholders, and a control nobody can change.
					entry.actions.length > 0 &&
					entry.offPage !== true &&
					entry.value !== REDACTED &&
					!isSecretControl(entry.ref),
			)
			.map((entry) => [entry.ref, entry]),
	);
	const wanted = proposal.values.filter((each) => onPage.has(each.ref));
	const { applied } = await stageChanges(agent, wanted);
	const staged = applied.flatMap(({ ref, key, before, value }) =>
		isPageToolKey(key) ? [{ ref, key, label: onPage.get(ref)?.label, before, value }] : [],
	);
	const skipped = proposal.values.filter(
		(each) => !staged.some((done) => done.ref === each.ref && done.key === each.key),
	);
	return { status: "applied", staged, skipped };
}

/**
 * **Revert**: puts back every value that the page tools changed since the last save, and keeps the
 * person's own changes, also a later one on the same control. Resolves with what it could not put
 * back. `staged.revert()` would overwrite a control that the person edited after the proposal.
 */
export async function revertPageTools(): Promise<readonly { ref: string; key: string }[]> {
	const { history } = await pageBridge();
	return history.undoSource("agent");
}

/**
 * A save that the person started succeeded: the page forgets its history, so a later **Revert**
 * never puts back a value that is saved now. A failed or cancelled save calls nothing, and **Revert**
 * stays. A staged value in another form on the page stays on the page, unsaved, without **Revert**.
 */
export async function pageSaved(): Promise<void> {
	const { history } = await pageBridge();
	history.clear();
}
