import type { MentoringPlan } from "@/api/types.gen";

import type { MilestoneRow, MomentRow, PlanForm } from "./plan-form";

type Problem = MentoringPlan["problems"][number];

/** A place in the form that can show a problem, such as `name` or `milestones.<row>.when`. */
export type PlanField = string;

export interface PlacedProblems {
	/** What is wrong with each field, in the order of the form. */
	fields: ReadonlyMap<PlanField, string>;
	/** What belongs to no field of the form. */
	other: readonly string[];
}

const PLAN_FIELDS = ["name", "goal", "startsOn", "endsOn", "timeZone"] as const;
const MILESTONE_FIELDS = ["name", "when"] as const;
const MOMENT_FIELDS = ["milestone", "days", "day", "time", "help"] as const;

const ROW_PATH = /^(?<list>milestones|moments)\[(?<index>\d+)\](?:\.(?<property>\w+))?/u;

interface Place {
	field: PlanField;
	message?: string;
}

function placeOf(path: string, saved: PlanForm): Place | undefined {
	if (path === "milestones" || path === "moments" || isOneOf(PLAN_FIELDS, path)) {
		return { field: path };
	}
	const { list, index, property } = ROW_PATH.exec(path)?.groups ?? {};
	if (list === "milestones") {
		const row = saved.milestones[Number(index)];
		return row && milestonePlace(`milestones.${row.id}`, property);
	}
	if (list === "moments") {
		const row = saved.moments[Number(index)];
		return row && momentPlace(`moments.${row.id}`, property);
	}
	return undefined;
}

function milestonePlace(row: string, property: string | undefined): Place | undefined {
	switch (property) {
		case "name": {
			return { field: `${row}.name` };
		}
		// A problem of the whole milestone is that it has no date, or two.
		case undefined:
		case "date":
		case "daysAfterJoining": {
			return { field: `${row}.when` };
		}
		// The page never shows a key, so it says what to do instead of what the key is.
		case "key": {
			return {
				field: `${row}.name`,
				message: "This milestone was not saved correctly. Remove it and add it again.",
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
		case "milestone": {
			return { field: `${row}.milestone`, message: "Choose the milestone." };
		}
		default: {
			return isOneOf(MOMENT_FIELDS, property) ? { field: `${row}.${property}` } : undefined;
		}
	}
}

function isOneOf<Value extends string>(values: readonly Value[], value: string): value is Value {
	return values.some((each) => each === value);
}

function milestoneValues(row: MilestoneRow): Record<(typeof MILESTONE_FIELDS)[number], unknown> {
	return { name: row.name, when: [row.when, row.date, row.daysAfterJoining] };
}

function momentValues(row: MomentRow): Record<(typeof MOMENT_FIELDS)[number], unknown> {
	return {
		milestone: row.milestone,
		days: [row.side, row.days],
		day: row.day,
		time: row.time,
		help: row.help,
	};
}

/** The value of every field, in the order of the form. */
function fieldValues(form: PlanForm): Map<PlanField, string> {
	const values: [PlanField, unknown][] = PLAN_FIELDS.map((field) => [field, form[field]]);
	for (const row of form.milestones) {
		const rowValues = milestoneValues(row);
		values.push(
			...MILESTONE_FIELDS.map((field): [PlanField, unknown] => [
				`milestones.${row.id}.${field}`,
				rowValues[field],
			]),
		);
	}
	values.push(["milestones", form.milestones.length]);
	for (const row of form.moments) {
		const rowValues = momentValues(row);
		values.push(
			...MOMENT_FIELDS.map((field): [PlanField, unknown] => [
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
	saved: PlanForm,
	form: PlanForm,
): PlacedProblems {
	const messages = new Map<PlanField, string[]>();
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
	const fields = new Map<PlanField, string>();
	for (const [field, value] of fieldValues(form)) {
		const wrong = messages.get(field);
		if (wrong !== undefined && value === before.get(field)) {
			fields.set(field, wrong.join(" "));
		}
	}
	return { fields, other };
}
