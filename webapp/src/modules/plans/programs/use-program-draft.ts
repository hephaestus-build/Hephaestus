import { useState } from "react";

import type { ProgramDocument } from "@/api/types.gen";

import {
	mergePrograms,
	type ProgramForm,
	sameProgram,
	toProgramDocument,
	toProgramForm,
} from "./program-form";

interface DraftState {
	/** The answer of the server that `base` was read from. */
	answer: ProgramDocument;
	base: ProgramForm;
	form: ProgramForm;
	/** What the last save sent. Its own answer is no change by somebody else. */
	sent?: ProgramForm;
	changedElsewhere: boolean;
}

function start(answer: ProgramDocument): DraftState {
	const base = toProgramForm(answer);
	return { answer, base, form: base, changedElsewhere: false };
}

function receive(state: DraftState, answer: ProgramDocument): DraftState {
	const base = toProgramForm(answer);
	if (state.sent !== undefined && sameProgram(base, state.sent)) {
		return { answer, base, form: state.form, changedElsewhere: false };
	}
	if (sameProgram(base, state.base)) {
		return { ...state, answer, base };
	}
	const form = mergePrograms(state.base, state.form, base);
	return { answer, base, form, changedElsewhere: !sameProgram(form, base) };
}

/**
 * The draft that an admin edits, over the draft that the server holds. A new answer of the server folds
 * in and keeps what was typed here.
 */
export function useProgramDraft(answer: ProgramDocument) {
	const [stored, setState] = useState(() => start(answer));
	const state = stored.answer === answer ? stored : receive(stored, answer);
	if (state !== stored) {
		setState(state);
	}
	const { base, form } = state;
	return {
		saved: base,
		form,
		changed: !sameProgram(base, form),
		changedElsewhere: state.changedElsewhere,
		edit: (change: (form: ProgramForm) => ProgramForm) =>
			setState((current) => ({ ...current, form: change(current.form) })),
		discard: () =>
			setState((current) => ({ ...current, form: current.base, changedElsewhere: false })),
		/** The document to save now. */
		send: () => {
			setState((current) => ({ ...current, sent: current.form }));
			return toProgramDocument(form);
		},
	};
}
