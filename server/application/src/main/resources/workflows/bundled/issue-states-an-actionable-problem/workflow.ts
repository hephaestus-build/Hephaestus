import { defineWorkflow, type ReviewOptions } from "@hephaestus/practice-scripts";
import { issueShape, scm } from "@hephaestus/practice-scripts/scm";

export default defineWorkflow(async (ctx) => {
	const options = await ctx.read<ReviewOptions>("read-work", async (from) => {
		const work = scm(from, "scm.issue");
		const shape = issueShape(work.item);
		const { body, issueType, labels, emptyOrTitleEcho, hasDeliverableType, looksUmbrella } = shape;
		return {
			leads: [],
			facts: {
				bodyLength: body.length,
				labelCount: labels.length,
				emptyOrTitleEcho: emptyOrTitleEcho ? 1 : 0,
				hasDeliverableType: hasDeliverableType ? 1 : 0,
				looksUmbrella: looksUmbrella ? 1 : 0,
			},
			directions: [
				...shape.bodyDirections,
				`Captured: ${String(body.length)} body character(s); labels ${labels.join(", ") || "none"}; native type ${issueType || "none"}.`,
				"Judge the standard once over the title, the whole body, the comments and any materialised document the issue delegates to.",
			],
		};
	});
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment, options);
	});
});
