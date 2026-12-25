import type { MentoringPlanDocument, PlanMilestone, WeeklyPlanMoment } from "@/api/types.gen";

type PlanMoment = NonNullable<MentoringPlanDocument["moments"]>[number];

export interface MilestoneRow {
	/** Names the row while it is edited. Equal to the key, except for a key that is missing or used twice. */
	id: string;
	/** Stays the same when the texts change, because people's own changes and stored moments point at it. */
	key: string;
	name: string;
	when: "DATE" | "AFTER_JOINING";
	/** An ISO day, or empty. */
	date: string;
	daysAfterJoining: number | null;
}

export interface MomentRow {
	id: string;
	key: string;
	type: PlanMoment["type"];
	/** The key of the milestone, or empty. */
	milestone: string;
	/** How far from the milestone, without a sign: `side` holds the direction. */
	days: number | null;
	side: "BEFORE" | "ON" | "AFTER";
	day: NonNullable<WeeklyPlanMoment["day"]> | null;
	/** `HH:mm`, or empty. */
	time: string;
	help: string;
}

/** A plan as its form holds it. An empty text or `null` is a field that nobody filled yet. */
export interface PlanForm {
	name: string;
	goal: string;
	startsOn: string;
	endsOn: string;
	timeZone: string;
	milestones: MilestoneRow[];
	moments: MomentRow[];
}

export function newMilestone(): MilestoneRow {
	const key = crypto.randomUUID();
	return { id: key, key, name: "", when: "DATE", date: "", daysAfterJoining: null };
}

export function newMoment(type: MomentRow["type"]): MomentRow {
	const key = crypto.randomUUID();
	return {
		id: key,
		key,
		type,
		milestone: "",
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
 * The saved draft as a form. A draft can miss any field, and the server writes a missing one as `null`,
 * also a whole milestone or moment.
 */
export function toPlanForm(plan: MentoringPlanDocument): PlanForm {
	const milestones: readonly (PlanMilestone | null)[] = plan.milestones ?? [];
	const moments: readonly (PlanMoment | null)[] = plan.moments ?? [];
	const milestoneKeys = keysOf(milestones, "milestone");
	const milestoneIds = idsOf(milestoneKeys);
	const momentKeys = keysOf(moments, "moment");
	const momentIds = idsOf(momentKeys);
	return {
		name: plan.name ?? "",
		goal: plan.goal ?? "",
		startsOn: plan.startsOn ?? "",
		endsOn: plan.endsOn ?? "",
		timeZone: plan.timeZone ?? "",
		milestones: milestones.map((milestone, index) => {
			const date = milestone?.date ?? "";
			const daysAfterJoining = milestone?.daysAfterJoining ?? null;
			return {
				id: milestoneIds[index] ?? "",
				key: milestoneKeys[index] ?? "",
				name: milestone?.name ?? "",
				when: date === "" && daysAfterJoining !== null ? "AFTER_JOINING" : "DATE",
				date,
				daysAfterJoining,
			};
		}),
		moments: moments.map((moment, index) => {
			const days = moment?.type === "AROUND_MILESTONE" ? (moment.days ?? null) : null;
			return {
				id: momentIds[index] ?? "",
				key: momentKeys[index] ?? "",
				type: moment?.type ?? "WEEKLY",
				milestone: moment?.type === "AROUND_MILESTONE" ? (moment.milestone ?? "") : "",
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
export function toPlanDocument(form: PlanForm): MentoringPlanDocument {
	return {
		name: form.name || undefined,
		goal: form.goal || undefined,
		startsOn: form.startsOn || undefined,
		endsOn: form.endsOn || undefined,
		timeZone: form.timeZone || undefined,
		milestones: form.milestones.map(({ key, name, when, date, daysAfterJoining }) => ({
			key,
			name: name || undefined,
			...(when === "DATE"
				? { date: date || undefined }
				: { daysAfterJoining: daysAfterJoining ?? undefined }),
		})),
		moments: form.moments.map((moment) => {
			const { type, key, time, help } = moment;
			const both = { key, time: time || undefined, help: help || undefined };
			return type === "WEEKLY"
				? { type, ...both, day: moment.day ?? undefined }
				: {
						type,
						...both,
						milestone: moment.milestone || undefined,
						days: signedDays(moment),
					};
		}),
	};
}

/** Whether two forms save the same document. What a form keeps but does not send does not count. */
export function samePlan(one: PlanForm, other: PlanForm): boolean {
	return JSON.stringify(toPlanDocument(one)) === JSON.stringify(toPlanDocument(other));
}

/** A milestone that goes takes itself out of the moments around it, so no moment points at nothing. */
export function withoutMilestone(form: PlanForm, id: string): PlanForm {
	const removed = form.milestones.find((milestone) => milestone.id === id);
	const milestones = form.milestones.filter((milestone) => milestone.id !== id);
	const stillThere = milestones.some((milestone) => milestone.key === removed?.key);
	return {
		...form,
		milestones,
		moments: stillThere
			? form.moments
			: form.moments.map((moment) =>
					moment.milestone === removed?.key ? { ...moment, milestone: "" } : moment,
				),
	};
}

/**
 * Somebody else saved the draft while this form was open: their plan, with every field that was changed
 * here since `base` kept as it is here.
 */
export function mergePlans(base: PlanForm, mine: PlanForm, theirs: PlanForm): PlanForm {
	return {
		...mergeFields(base, mine, theirs),
		milestones: mergeRows(base.milestones, mine.milestones, theirs.milestones),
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
