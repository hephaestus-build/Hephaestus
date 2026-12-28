import {
	agent,
	decideEach,
	evidence,
	judge,
	parallel,
	result,
	work,
	z,
	type Person,
	type Practice,
	type Result,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Preview each new view",
	phases: [{ title: "Find new views" }, { title: "Trace previews to the views they render" }],
};

const discovery = z.object({
	views: z.array(z.object({ name: z.string().min(1), evidence })),
});

async function check(practice: Practice, person: Person | null): Promise<Result> {
	const parts = await work.parts({
		sources: ["scm.pull-request.diff"],
		files: (path) => path.endsWith(".swift"),
	});
	if (parts.length === 0) {
		return { outcome: "DOES_NOT_APPLY", reason: "The capture has no changed Swift files." };
	}
	const discovered = await parallel(
		parts.map(
			(part) => async () =>
				agent(
					`Find each new SwiftUI view type and quote its added declaration. Check declarations split across lines. Distinguish new types from edits to existing types.\n\n${judge(practice, person)}`,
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
	const facts = JSON.stringify(views);
	const answers = await decideEach(
		`${judge(practice, person)}\nTrace each view to its preview. Check its sample data and any host that renders it. Search the captured files for uses of the view and its hosts.`,
		z.array(z.json()).parse(JSON.parse(facts)),
		{ phase: "Trace previews to the views they render", schema: result },
	);
	const problems = answers.flatMap(({ verdict }) =>
		verdict.outcome === "NOT_MET" ? verdict.problems : [],
	);
	if (problems.length > 0) {
		return {
			outcome: "NOT_MET",
			reason: "Some new views lack representative previews or states.",
			problems,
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
				reason: "Each new presentation has a preview with representative data and states.",
				evidence: places,
			}
		: {
				outcome: "DOES_NOT_APPLY",
				reason: "The captured change adds no SwiftUI presentation to assess.",
			};
}

export default (async ({ practices }) => {
	const answers = await parallel(
		practices.flatMap((practice) =>
			(practice.people.length === 0 ? [null] : practice.people).map((person) => async () => ({
				...(await check(practice, person)),
				practice: practice.key,
				person: person?.id ?? null,
			})),
		),
	);
	return answers.filter((answer) => answer !== null);
}) satisfies Workflow;
