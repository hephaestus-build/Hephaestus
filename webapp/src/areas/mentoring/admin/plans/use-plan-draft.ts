import { useState } from "react";

import type { MentoringPlanDocument } from "@/api/types.gen";

import { mergePlans, type PlanForm, samePlan, toPlanDocument, toPlanForm } from "./plan-form";

interface DraftState {
	/** The answer of the server that `base` was read from. */
	answer: MentoringPlanDocument;
	base: PlanForm;
	form: PlanForm;
	/** What the last save sent. Its own answer is no change by somebody else. */
	sent?: PlanForm;
	changedElsewhere: boolean;
}

function start(answer: MentoringPlanDocument): DraftState {
	const base = toPlanForm(answer);
	return { answer, base, form: base, changedElsewhere: false };
}

function receive(state: DraftState, answer: MentoringPlanDocument): DraftState {
	const base = toPlanForm(answer);
	if (state.sent !== undefined && samePlan(base, state.sent)) {
		return { answer, base, form: state.form, changedElsewhere: false };
	}
	if (samePlan(base, state.base)) {
		return { ...state, answer, base };
	}
	const form = mergePlans(state.base, state.form, base);
	return { answer, base, form, changedElsewhere: !samePlan(form, base) };
}

/**
 * The draft that an admin edits, over the draft that the server holds. A new answer of the server folds
 * in and keeps what was typed here.
 */
export function usePlanDraft(answer: MentoringPlanDocument) {
	const [stored, setState] = useState(() => start(answer));
	const state = stored.answer === answer ? stored : receive(stored, answer);
	if (state !== stored) {
		setState(state);
	}
	const { base, form } = state;
	return {
		saved: base,
		form,
		changed: !samePlan(base, form),
		changedElsewhere: state.changedElsewhere,
		edit: (change: (form: PlanForm) => PlanForm) =>
			setState((current) => ({ ...current, form: change(current.form) })),
		discard: () =>
			setState((current) => ({ ...current, form: current.base, changedElsewhere: false })),
		/** The document to save now. */
		send: () => {
			setState((current) => ({ ...current, sent: current.form }));
			return toPlanDocument(form);
		},
	};
}
