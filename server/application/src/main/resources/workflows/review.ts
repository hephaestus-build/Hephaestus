import { parallel, workflow, type Workflow } from "@hephaestus/workflow";
import { save } from "@hephaestus/workflow/review";

export const meta = { name: "Review", phases: [{ title: "Practices" }] };

export default (async ({ practices }) => {
	// Practices that share a workflow are checked in one call. With the default workflow each one ends by itself.
	const groups = Map.groupBy(practices, ({ key, workflow: name }) =>
		name === "default" ? `default ${key}` : name,
	);
	await parallel(
		[...groups.values()].map((group) => async () => {
			const [first] = group;
			if (first !== undefined) {
				const label = group.map(({ name }) => name).join(", ");
				await save(await workflow(first.workflow, { practices: group }, { label }));
			}
		}),
	);
	return [];
}) satisfies Workflow;
