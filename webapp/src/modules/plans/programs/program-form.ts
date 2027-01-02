import type { ProgramDocument, ProgramStep, WeeklyProgramMoment } from "@/api/types.gen";

type ProgramMoment = NonNullable<ProgramDocument["moments"]>[number];

export interface StepRow {
	/** Names the row while it is edited. Equal to the key, except for a key that is missing or used twice. */
	id: string;
	/** People's own changes and the stored moments point at it. A published step keeps its name under its key. */
	key: string;
	name: string;
	when: "DATE" | "AFTER_DAYS";
	/** An ISO day, or empty. */
	dueOn: string;
	dueAfterDays: number | null;
}

export interface MomentRow {
	id: string;
	key: string;
	type: ProgramMoment["type"];
	/** The key of the step, or empty. */
	step: string;
	/** How far from the step, without a sign: `side` holds the direction. */
	days: number | null;
	side: "BEFORE" | "ON" | "AFTER";
	day: NonNullable<WeeklyProgramMoment["day"]> | null;
	/** `HH:mm`, or empty. */
	time: string;
	help: string;
}

/** A program as its form holds it. An empty text or `null` is a field that nobody filled yet. */
export interface ProgramForm {
	name: string;
	purpose: string;
	startsOn: string;
	endsOn: string;
	timeZone: string;
	steps: StepRow[];
	moments: MomentRow[];
}

export function newStep(): StepRow {
	const key = crypto.randomUUID();
	return { id: key, key, name: "", when: "DATE", dueOn: "", dueAfterDays: null };
}

export function newMoment(type: MomentRow["type"]): MomentRow {
	const key = crypto.randomUUID();
	return {
		id: key,
		key,
		type,
		step: "",
		days: null,
		side: "BEFORE",
		day: null,
		time: "",
		help: "",
	};
}

/** The key of each row, with one that depends on the place for a row that the API saved without a key. */
function keysOf(rows: readonly ({ key?: string } | null)[], kind: string): string[] {
	return rows.map((row, index) => row?.key ?? `unnamed-${kind}-${index + 1}`);
}

function idsOf(keys: readonly string[]): string[] {
	return keys.map((key, index) => {
		const earlier = keys.slice(0, index).filter((other) => other === key).length;
		return earlier === 0 ? key : `${key}.${earlier + 1}`;
	});
}

/**
 * The saved draft as a form. A draft can miss any field, and a whole step or moment can
 * be `null`.
 */
export function toProgramForm(program: ProgramDocument): ProgramForm {
	const steps: readonly (ProgramStep | null)[] = program.steps ?? [];
	const moments: readonly (ProgramMoment | null)[] = program.moments ?? [];
	const stepKeys = keysOf(steps, "step");
	const stepIds = idsOf(stepKeys);
	const momentKeys = keysOf(moments, "moment");
	const momentIds = idsOf(momentKeys);
	return {
		name: program.name ?? "",
		purpose: program.purpose ?? "",
		startsOn: program.startsOn ?? "",
		endsOn: program.endsOn ?? "",
		timeZone: program.timeZone ?? "",
		steps: steps.map((step, index) => {
			const dueOn = step?.dueOn ?? "";
			const dueAfterDays = step?.dueAfterDays ?? null;
			return {
				id: stepIds[index] ?? "",
				key: stepKeys[index] ?? "",
				name: step?.name ?? "",
				when: dueOn === "" && dueAfterDays !== null ? "AFTER_DAYS" : "DATE",
				dueOn,
				dueAfterDays,
			};
		}),
		moments: moments.map((moment, index) => {
			const days = moment?.type === "AROUND_STEP" ? (moment.days ?? null) : null;
			return {
				id: momentIds[index] ?? "",
				key: momentKeys[index] ?? "",
				type: moment?.type ?? "WEEKLY",
				step: moment?.type === "AROUND_STEP" ? (moment.step ?? "") : "",
				days: days === null ? null : Math.abs(days),
				side: sideOf(days),
				day: moment?.type === "WEEKLY" ? (moment.day ?? null) : null,
				// The server writes seconds, and the field takes hours and minutes.
				time: (moment?.time ?? "").slice(0, 5),
				help: moment?.help ?? "",
			};
		}),
	};
}

function sideOf(days: number | null): MomentRow["side"] {
	if (days === 0) {
		return "ON";
	}
	return days !== null && days > 0 ? "AFTER" : "BEFORE";
}

function signedDays({ days, side }: MomentRow): number | undefined {
	if (side === "ON") {
		return 0;
	}
	if (days === null) {
		return undefined;
	}
	return side === "BEFORE" ? 0 - Math.abs(days) : Math.abs(days);
}

/** The document that a form saves. It leaves out what nobody filled, so the server names it as a problem. */
export function toProgramDocument(form: ProgramForm): ProgramDocument {
	return {
		name: form.name || undefined,
		purpose: form.purpose || undefined,
		startsOn: form.startsOn || undefined,
		endsOn: form.endsOn || undefined,
		timeZone: form.timeZone || undefined,
		steps: form.steps.map(({ key, name, when, dueOn, dueAfterDays }) => ({
			key,
			name: name || undefined,
			...(when === "DATE"
				? { dueOn: dueOn || undefined }
				: { dueAfterDays: dueAfterDays ?? undefined }),
		})),
		moments: form.moments.map((moment) => {
			const { type, key, time, help } = moment;
			const both = { key, time: time || undefined, help: help || undefined };
			return type === "WEEKLY"
				? { type, ...both, day: moment.day ?? undefined }
				: {
						type,
						...both,
						step: moment.step || undefined,
						days: signedDays(moment),
					};
		}),
	};
}

/** Whether two forms save the same document. What a form keeps but does not send does not count. */
export function sameProgram(one: ProgramForm, other: ProgramForm): boolean {
	return JSON.stringify(toProgramDocument(one)) === JSON.stringify(toProgramDocument(other));
}

/** A step that goes takes itself out of the moments around it, so no moment points at nothing. */
export function withoutStep(form: ProgramForm, id: string): ProgramForm {
	const removed = form.steps.find((step) => step.id === id);
	const steps = form.steps.filter((step) => step.id !== id);
	const stillThere = steps.some((step) => step.key === removed?.key);
	return {
		...form,
		steps,
		moments: stillThere
			? form.moments
			: form.moments.map((moment) =>
					moment.step === removed?.key ? { ...moment, step: "" } : moment,
				),
	};
}

/**
 * Somebody else saved the draft while this form was open: their program, with every field that was changed
 * here since `base` kept as it is here.
 */
export function mergePrograms(
	base: ProgramForm,
	mine: ProgramForm,
	theirs: ProgramForm,
): ProgramForm {
	return {
		...mergeFields(base, mine, theirs),
		steps: mergeRows(base.steps, mine.steps, theirs.steps),
		moments: mergeRows(base.moments, mine.moments, theirs.moments),
	};
}

function mergeFields<Fields extends object>(base: Fields, mine: Fields, theirs: Fields): Fields {
	const merged = { ...theirs };
	for (const field in mine) {
		if (mine[field] !== base[field]) {
			merged[field] = mine[field];
		}
	}
	return merged;
}

function mergeRows<Row extends { id: string }>(
	base: readonly Row[],
	mine: readonly Row[],
	theirs: readonly Row[],
): Row[] {
	const find = (rows: readonly Row[], id: string) => rows.find((row) => row.id === id);
	const theirRows = theirs.flatMap((their) => {
		const before = find(base, their.id);
		const here = find(mine, their.id);
		if (here === undefined) {
			// Either they added it, or it was removed here.
			return before === undefined ? [their] : [];
		}
		return [before === undefined ? here : mergeFields(before, here, their)];
	});
	const onlyHere = mine.filter(
		(here) =>
			find(theirs, here.id) === undefined &&
			JSON.stringify(here) !== JSON.stringify(find(base, here.id)),
	);
	return [...theirRows, ...onlyHere];
}
