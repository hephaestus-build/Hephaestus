import { defineWorkflow, type ReviewOptions } from "@hephaestus/practice-scripts";
import { checkableItems, issueShape, scm, subIssueRollup } from "@hephaestus/practice-scripts/scm";

export default defineWorkflow(async (ctx) => {
	const options = await ctx.read<ReviewOptions>("read-work", async (from) => {
		const work = scm(from, "scm.issue");
		const shape = issueShape(work.item);
		const { body, labels, emptyOrTitleEcho } = shape;
		const checkboxes = checkableItems(body).length;
		const issueMentions = new Set((body.match(/(?:^|\s)#\d+\b/gu) ?? []).map((s) => s.trim())).size;
		const rollup = subIssueRollup(work.item);
		return {
			leads: [],
			facts: {
				bodyLength: body.length,
				emptyOrTitleEcho: emptyOrTitleEcho ? 1 : 0,
				checkboxes,
				childIssueRefs: issueMentions,
				...rollup.metrics,
			},
			directions: [
				...shape.bodyDirections,
				`Captured: ${String(checkboxes)} task-list item(s), ${String(issueMentions)} issue-number mention(s); labels ${labels.join(", ") || "none"}.`,
				`Captured: ${rollup.text}.`,
				"Judge the standard once over the title, whole body and captured discussion; these counts locate text and decide nothing.",
			],
		};
	});
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment, options);
	});
});
