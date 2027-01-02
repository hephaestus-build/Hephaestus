import type { OwnProgram, OwnStep } from "@/api/types.gen";
import { DRAFT_PROGRAM, FINAL_PROJECT } from "@/modules/plans/programs/program-examples";

const unchanged = (step: string, date: string): OwnStep => ({
	step,
	originallyDueOn: date,
	dueOn: date,
	daysLater: 0,
	status: "OPEN",
	leftOut: false,
});

/** A program that the person has not changed anything about. */
export const OWN_PROGRAM: OwnProgram = {
	id: DRAFT_PROGRAM.id,
	program: FINAL_PROJECT,
	ownSteps: [
		unchanged("first-demo", "2027-01-22"),
		unchanged("feedback-from-users", "2027-02-08"),
		unchanged("final-talk", "2027-02-24"),
	],
	contactName: "Grace Hopper",
	youAreContact: false,
};

/** The program with other words of the person about its first steps. */
export const ownProgramWith = (...changes: Partial<OwnStep>[]): OwnProgram => ({
	...OWN_PROGRAM,
	ownSteps: OWN_PROGRAM.ownSteps.map((own, index) => ({ ...own, ...changes[index] })),
});
