import type { PracticeDefinition, PracticeReleaseField, PracticeVersion } from "@/api/types.gen";

/** A current version must contain its definition; absence is a server contract error. */
export function currentDefinition(practice: {
	slug: string;
	currentVersion: Pick<PracticeVersion, "definition">;
}): PracticeDefinition {
	const { definition } = practice.currentVersion;
	if (definition === null) {
		throw new Error(`The current version of practice ${practice.slug} has no definition.`);
	}
	return definition;
}

/** A part of a practice's definition that can change on its own. */
export type PracticeDefinitionField = PracticeReleaseField["field"];

export const PRACTICE_DEFINITION_FIELDS = {
	NAME: { label: "Name", key: "name" },
	REVIEW_ON: { label: "Review on", key: "reviewOn" },
	APPLIES_WHEN: { label: "Applies when", key: "appliesWhen" },
	ABOUT: { label: "About", key: "about" },
	READS: { label: "Reads", key: "reads" },
	REVIEWED_BY: { label: "Reviewed by", key: "reviewedBy" },
	CRITERIA: { label: "Review criteria", key: "criteria" },
	QUESTIONS: { label: "Questions", key: "questions" },
	SCRIPT: { label: "Practice script", key: "script" },
	SCAN: { label: "Repository reviews", key: "scan" },
	LINE_NOTES: { label: "Line notes", key: "lineNotes" },
	GUIDANCE: { label: "Guidance", key: "guidance" },
} satisfies Record<PracticeDefinitionField, { label: string; key: keyof PracticeDefinition }>;
