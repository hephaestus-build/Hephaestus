import type { OwnMentoringPlan, OwnMilestone } from "@/api/types.gen";
import { DRAFT_PLAN, FINAL_PROJECT } from "@/areas/mentor/admin/plans/fixtures";

const asInThePlan = (milestone: string, date: string): OwnMilestone => ({
	milestone,
	planDate: date,
	date,
	daysLater: 0,
	status: "OPEN",
});

/** A plan that the person has not changed anything about. */
export const OWN_PLAN: OwnMentoringPlan = {
	id: DRAFT_PLAN.id,
	plan: FINAL_PROJECT,
	ownMilestones: [
		asInThePlan("first-demo", "2027-01-22"),
		asInThePlan("feedback-from-users", "2027-02-08"),
		asInThePlan("final-talk", "2027-02-24"),
	],
	contactName: "Grace Hopper",
	youAreContact: false,
	inAudience: true,
	publishedVersion: 1,
	homeNew: false,
};

/** The plan with other words of the person about its first milestones. */
export const ownPlanWith = (...changes: Partial<OwnMilestone>[]): OwnMentoringPlan => ({
	...OWN_PLAN,
	ownMilestones: OWN_PLAN.ownMilestones.map((own, index) => ({ ...own, ...changes[index] })),
});
