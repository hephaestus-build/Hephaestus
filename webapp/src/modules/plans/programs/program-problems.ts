import type { Program } from "@/api/types.gen";

import type { StepRow, MomentRow, ProgramForm } from "./program-form";

type Problem = Program["problems"][number];

/** A place in the form that can show a problem, such as `name` or `steps.<row>.when`. */
export type ProgramField = string;

export interface PlacedProblems {
	/** What is wrong with each field, in the order of the form. */
	fields: ReadonlyMap<ProgramField, string>;
	/** What belongs to no field of the form. */
	other: readonly string[];
}

const PROGRAM_FIELDS = ["name", "purpose", "startsOn", "endsOn", "timeZone"] as const;
const STEP_FIELDS = ["name", "when"] as const;
const MOMENT_FIELDS = ["step", "days", "day", "time", "help"] as const;

const ROW_PATH = /^(?<list>steps|moments)\[(?<index>\d+)\](?:\.(?<property>\w+))?/u;

interface Place {
	field: ProgramField;
	message?: string;
}

function placeOf(path: string, saved: ProgramForm): Place | undefined {
	if (path === "steps" || path === "moments" || isOneOf(PROGRAM_FIELDS, path)) {
		return { field: path };
	}
	const { list, index, property } = ROW_PATH.exec(path)?.groups ?? {};
	if (list === "steps") {
		const row = saved.steps[Number(index)];
		return row && stepPlace(`steps.${row.id}`, property);
	}
	if (list === "moments") {
		const row = saved.moments[Number(index)];
		return row && momentPlace(`moments.${row.id}`, property);
	}
	return undefined;
}

function stepPlace(row: string, property: string | undefined): Place | undefined {
	switch (property) {
		case "name": {
			return { field: `${row}.name` };
		}
		// A problem of the whole step is that it has no due date, or two.
		case undefined:
		case "dueOn":
		case "dueAfterDays": {
			return { field: `${row}.when` };
		}
		// The page never shows a key, so it says what to do instead of what the key is.
		case "key": {
			return {
				field: `${row}.name`,
				message: "This step was not saved correctly. Remove it and add it again.",
			};
		}
		default: {
			return undefined;
		}
	}
}

function momentPlace(row: string, property: string | undefined): Place | undefined {
	switch (property) {
		case undefined: {
			return { field: `${row}.help` };
		}
		case "key": {
			return {
				field: `${row}.help`,
				message: "This moment was not saved correctly. Remove it and add it again.",
			};
		}
		// The server lists the keys to choose from, and the page never shows a key.
		case "step": {
			return { field: `${row}.step`, message: "Choose the step." };
		}
		default: {
			return isOneOf(MOMENT_FIELDS, property) ? { field: `${row}.${property}` } : undefined;
		}
	}
}

function isOneOf<Value extends string>(values: readonly Value[], value: string): value is Value {
	return values.some((each) => each === value);
}

function stepValues(row: StepRow): Record<(typeof STEP_FIELDS)[number], unknown> {
	return { name: row.name, when: [row.when, row.dueOn, row.dueAfterDays] };
}

function momentValues(row: MomentRow): Record<(typeof MOMENT_FIELDS)[number], unknown> {
	return {
		step: row.step,
		days: [row.side, row.days],
		day: row.day,
		time: row.time,
		help: row.help,
	};
}

/** The value of every field, in the order of the form. */
function fieldValues(form: ProgramForm): Map<ProgramField, string> {
	const values: [ProgramField, unknown][] = PROGRAM_FIELDS.map((field) => [field, form[field]]);
	for (const row of form.steps) {
		const rowValues = stepValues(row);
		values.push(
			...STEP_FIELDS.map((field): [ProgramField, unknown] => [
				`steps.${row.id}.${field}`,
				rowValues[field],
			]),
		);
	}
	values.push(["steps", form.steps.length]);
	for (const row of form.moments) {
		const rowValues = momentValues(row);
		values.push(
			...MOMENT_FIELDS.map((field): [ProgramField, unknown] => [
				`moments.${row.id}.${field}`,
				rowValues[field],
			]),
		);
	}
	values.push(["moments", form.moments.length]);
	return new Map(values.map(([field, value]) => [field, JSON.stringify(value)]));
}

/**
 * Puts each problem of the saved draft at its field. The server names a row by its place in the saved
 * list, so a row that moved since keeps its problem. A field that changed since the save shows none: only
 * the next save can tell whether it is still wrong.
 */
export function placeProblems(
	problems: readonly Problem[],
	saved: ProgramForm,
	form: ProgramForm,
): PlacedProblems {
	const messages = new Map<ProgramField, string[]>();
	const other: string[] = [];
	for (const problem of problems) {
		const place = placeOf(problem.field, saved);
		if (place === undefined) {
			other.push(problem.message);
			continue;
		}
		const message = place.message ?? problem.message;
		const earlier = messages.get(place.field) ?? [];
		messages.set(place.field, earlier.includes(message) ? earlier : [...earlier, message]);
	}
	const before = fieldValues(saved);
	const fields = new Map<ProgramField, string>();
	for (const [field, value] of fieldValues(form)) {
		const wrong = messages.get(field);
		if (wrong !== undefined && value === before.get(field)) {
			fields.set(field, wrong.join(" "));
		}
	}
	return { fields, other };
}

/** The problems for a list away from the fields, where a message has to name its step or its moment itself. */
export function listProblems(
	fields: PlacedProblems["fields"],
	{ steps, moments }: ProgramForm,
): { field: ProgramField; message: string }[] {
	const rows = new Map<string, string>([
		...steps.map(({ id }, index) => [`steps.${id}`, `Step ${index + 1}`] as const),
		...moments.map(({ id }, index) => [`moments.${id}`, `Moment ${index + 1}`] as const),
	]);
	return [...fields].map(([field, message]) => {
		const row = rows.get(field.slice(0, field.lastIndexOf(".")));
		return { field, message: row === undefined ? message : `${row}: ${message}` };
	});
}
