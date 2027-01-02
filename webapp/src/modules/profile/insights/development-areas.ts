import type { LearningOutcome, ReviewQuestion } from "@/api/types.gen";
import type { CompetencyEvidence } from "@/domain/learning/CompetencyEvidence";
import type { EntryRef } from "@/domain/learning/learning-entry";
import type { OwnQuestion } from "@/domain/learning/question-status";

/**
 * The competencies of the workspace, each with the reader's own questions that count for it. A
 * question that counts for no listed competency goes to `other`, so that none is lost.
 */
export function developmentAreas(
	learning: readonly LearningOutcome[],
	reviewed: readonly ReviewQuestion[],
): { competencies: CompetencyEvidence<OwnQuestion>[]; other: OwnQuestion[] } {
	const competencies = learning.filter(({ type }) => type === "COMPETENCY");
	const questionsOf = (key: string) =>
		reviewed.filter(({ outcomes }) => outcomes.includes(key)).flatMap(ownQuestion);
	return {
		competencies: competencies.map(({ key, name, summary, icon, color, helpedBy }) => ({
			key,
			name,
			summary,
			icon,
			color,
			questions: questionsOf(key),
			outcomes: helpedBy
				.filter(({ type }) => type === "LEARNING_OUTCOME")
				.map((outcome) => ({
					key: outcome.key,
					name: outcome.name,
					questions: questionsOf(outcome.key),
				})),
		})),
		other: reviewed
			.filter(({ outcomes }) => !competencies.some(({ key }) => outcomes.includes(key)))
			.flatMap(ownQuestion),
	};
}

/** Only the reader's own work has a status. A question about the work of everyone stays out. */
function ownQuestion({ id, question, status, change }: ReviewQuestion): OwnQuestion[] {
	return status === undefined ? [] : [{ key: String(id), question, status, change }];
}

/**
 * The questions of the reader about any one entry. An outcome has those that count for it, as its
 * row does. An activity or a resource has those that name it.
 */
export function entryQuestions(
	key: string,
	learning: readonly LearningOutcome[],
	reviewed: readonly ReviewQuestion[],
): OwnQuestion[] {
	const isOutcome = learning.some((outcome) => outcome.key === key);
	return reviewed
		.filter(({ outcomes, relevantTo, basedOn }) =>
			(isOutcome ? outcomes : [...relevantTo, ...basedOn]).includes(key),
		)
		.flatMap(ownQuestion);
}

/**
 * What a person can try for an outcome: activities before resources, each in the order of the
 * workspace. A competency also has what helps with its learning outcomes.
 */
export function thingsToTry(
	{ type, helpedBy }: Pick<LearningOutcome, "type" | "helpedBy">,
	learning: readonly LearningOutcome[],
): EntryRef[] {
	const below = new Set(type === "COMPETENCY" ? helpedBy.map(({ key }) => key) : []);
	const help = [
		...helpedBy,
		...learning.filter(({ key }) => below.has(key)).flatMap((outcome) => outcome.helpedBy),
	];
	const each = [...new Map(help.map((entry) => [entry.key, entry])).values()];
	return ["ACTIVITY", "RESOURCE"].flatMap((kind) => each.filter((entry) => entry.kind === kind));
}
