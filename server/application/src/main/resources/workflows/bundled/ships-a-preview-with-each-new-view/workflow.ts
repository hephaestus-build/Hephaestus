import {
	agent,
	decideEach,
	evidence,
	judge,
	parallel,
	perPerson,
	reviewCheck,
	work,
	z,
	type ReviewCheck,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Preview each new view",
	phases: [{ title: "Find new views" }, { title: "Trace previews to the views they render" }],
};

const discovery = z.object({
	views: z.array(z.object({ name: z.string().min(1), evidence })),
});

export default (async ({ practices }) => {
	const parts = await work.parts({
		sources: ["scm.pull-request.diff"],
		files: (path) => path.endsWith(".swift"),
	});
	const discovered = await parallel(
		parts.map(
			(part) => async () =>
				agent(
					`Find each new SwiftUI view type and quote its added declaration. Check declarations split across lines. Distinguish new types from edits to existing types. Include all authors. Decide nothing about preview coverage.`,
					{ work: part, phase: "Find new views", label: part.title, schema: discovery },
				),
		),
	);
	const views = [
		...new Map(
			discovered
				.flatMap((answer) => answer?.views ?? [])
				.map((view) => [JSON.stringify([view.evidence.path, view.evidence.line, view.name]), view]),
		).values(),
	];
	return perPerson(practices, async (practice, person): Promise<ReviewCheck> => {
		if (parts.length === 0) {
			return { outcome: "DOES_NOT_APPLY", reason: "The capture has no changed Swift files." };
		}
		const answers = await decideEach(
			`${judge(practice, person)}\nFor a personal reviewCheck, assess only this person’s work. Use other views as context. Trace each view to its preview. Check its sample data and any host that renders it. Search the captured files for uses of the view and its hosts.`,
			views,
			{ phase: "Trace previews to the views they render", schema: reviewCheck },
		);
		const findings = answers.flatMap(({ verdict }) =>
			verdict.outcome === "NOT_MET" ? verdict.findings : [],
		);
		if (findings.length > 0) {
			return {
				outcome: "NOT_MET",
				reason: "Some new views lack representative previews or states.",
				findings,
			};
		}
		const uncertain = answers.flatMap(({ verdict }) =>
			verdict.outcome === "COULD_NOT_DETERMINE" ? [verdict] : [],
		);
		if (uncertain.length > 0 || discovered.includes(null)) {
			return {
				outcome: "COULD_NOT_DETERMINE",
				reason: "The change leaves some preview coverage unclear.",
				open: uncertain.flatMap(({ open }) => open ?? []),
			};
		}
		const places = answers.flatMap(({ verdict }) =>
			verdict.outcome === "MET" ? (verdict.evidence ?? []) : [],
		);
		return answers.some(({ verdict }) => verdict.outcome === "MET")
			? {
					outcome: "MET",
					reason: "Each assessed presentation has a preview with representative data and states.",
					evidence: places,
				}
			: {
					outcome: "DOES_NOT_APPLY",
					reason: "No new SwiftUI presentation applies to this review.",
				};
	});
}) satisfies Workflow;
