import {
	agent,
	decideEach,
	evidence,
	judge,
	notRead,
	parallel,
	type Practice,
	type Result,
	result,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Preview each new view",
	phases: [{ title: "Find new views" }, { title: "Trace previews to the views they render" }],
};

const preview = /^\s*#Preview\b|:\s*(?:SwiftUI\.)?PreviewProvider\b/u;
const discovery = z.object({
	views: z.array(z.object({ name: z.string().regex(/^[\p{L}_][\p{L}\p{N}_]*$/u), evidence })),
});

export default async function review({ practice }: { practice: Practice }): Promise<Result> {
	const pr = work.as("scm.pull_request");
	const paths = pr.change.paths ?? notRead("The list of changed files is unavailable.");
	if (!paths.some(({ path }) => path.endsWith(".swift"))) {
		return { outcome: "DOES_NOT_APPLY", reason: "The change has no Swift files." };
	}
	const swift = (pr.change.files() ?? notRead("The change is unavailable.")).filter(({ path }) =>
		path.endsWith(".swift"),
	);

	const parts = await work.parts({ sources: ["scm.pull-request.diff"] });
	const discovered = await parallel(
		parts.map(
			(part) => async () =>
				agent(
					`Find each new SwiftUI view type. Quote its added declaration. Check declarations split across lines and distinguish new types from edits to existing types.\n\n${practice.text}`,
					{
						work: part,
						phase: "Find new views",
						label: part.title,
						schema: discovery,
						check: (answer) =>
							answer.views.some(({ evidence: place }) => !place.added)
								? "Quote an added line of each new declaration."
								: undefined,
					},
				),
		),
	);
	const views = [
		...new Map(
			discovered
				.flatMap((response) => response.views)
				.map((view) => [
					`${view.evidence.path}:${view.evidence.line.toString()}:${view.name}`,
					view,
				]),
		).values(),
	];
	const uses = views.map((view, index) => {
		const call = new RegExp(`(?<![\\p{L}\\p{N}_])${view.name}\\s*\\(`, "u");
		const references = swift.flatMap((file) =>
			[...file.addedLines.values()]
				.filter((line) => call.test(line.text))
				.map((line) => {
					const host = views.findLast(
						(candidate) =>
							candidate.evidence.path === file.path && candidate.evidence.line < line.number,
					);
					return { ...line.evidence, possibleHost: host?.name ?? null };
				}),
		);
		return { index, ...view, references };
	});
	const previews = swift.flatMap((file) => {
		const added = [...file.addedLines.values()];
		return added
			.filter((line) => preview.test(line.text))
			.map((marker) => {
				const following = added.filter((line) => line.number >= marker.number);
				const possibleViews = uses.flatMap(({ index, name, references }) => {
					const hostNames = new Set([name, ...references.flatMap((ref) => ref.possibleHost ?? [])]);
					for (const line of following) {
						const calls = [...line.text.matchAll(/\b(?<name>[A-Z]\w*)\s*\(/gu)];
						if (
							calls.some(
								(match) => match.groups?.name !== undefined && hostNames.has(match.groups.name),
							)
						) {
							return [{ index, evidence: line.evidence }];
						}
					}
					return [];
				});
				return { path: file.path, marker: marker.evidence, possibleViews };
			});
	});
	if (uses.length === 0) {
		return {
			outcome: "DOES_NOT_APPLY",
			reason: "The captured change adds no SwiftUI view declaration.",
		};
	}
	const answers = await decideEach(
		`${judge(practice)}\nTrace each view to its preview. Check its sample data and any host that renders it.`,
		uses.map((view) => ({
			...view,
			previews: previews.filter((candidate) =>
				candidate.possibleViews.some(({ index }) => index === view.index),
			),
		})),
		{
			phase: "Trace previews to the views they render",
			data: { changedSwiftFiles: swift.map(({ path }) => path) },
			schema: result,
		},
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
	const open = answers.flatMap(({ verdict }) =>
		verdict.outcome === "COULD_NOT_DETERMINE" ? verdict.open : [],
	);
	if (open.length > 0) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The change leaves some preview coverage unclear.",
			open,
		};
	}
	const places = answers.flatMap(({ verdict }) =>
		verdict.outcome === "MET" ? verdict.evidence : [],
	);
	return places.length > 0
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
