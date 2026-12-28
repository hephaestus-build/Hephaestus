import { agent, judge, type Practice, result, type WorkLine, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Preview each new view",
	phases: [{ title: "Trace previews to the views they render" }],
};

const declaration =
	/^\s*(?:(?:private|fileprivate|internal|public|package|nonisolated)\s+)*struct\s+(?<name>\w+)\b[^{}]*:\s*(?:SwiftUI\.)?View\b/u;
const preview = /^\s*#Preview\b|:\s*(?:SwiftUI\.)?PreviewProvider\b/u;

const report = z.object({
	views: z.array(z.object({ index: z.int(), assessment: z.string().min(1) })),
	result,
});

const names = (lines: Iterable<WorkLine>) =>
	[...lines].flatMap((line) => {
		const name = declaration.exec(line.text)?.groups?.name;
		return name === undefined ? [] : [{ name, evidence: line.evidence }];
	});

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const swift = [...pr.change.files].filter(([path]) => path.endsWith(".swift"));

	const views = swift.flatMap(([, file]) => {
		const removed = new Set(names(file.removedLines.values()).map(({ name }) => name));
		return names(file.addedLines.values()).filter(({ name }) => !removed.has(name));
	});
	const uses = views.map((view, index) => {
		const call = new RegExp(`\\b${view.name}\\s*\\(`, "u");
		const references = swift.flatMap(([path, file]) =>
			[...file.addedLines.values()]
				.filter((line) => call.test(line.text))
				.map((line) => {
					const host = views.findLast(
						(candidate) =>
							candidate.evidence.path === path &&
							(candidate.evidence.line ?? Infinity) < line.number,
					);
					return { ...line.evidence, possibleHost: host?.name ?? null };
				}),
		);
		return { index, ...view, references };
	});
	const previews = swift.flatMap(([path, file]) => {
		const added = [...file.addedLines.values()];
		return added
			.filter((line) => preview.test(line.text))
			.map((marker) => {
				const candidates = added.filter(
					(line) => line.number > marker.number && line.number <= marker.number + 20,
				);
				const possibleViews = uses.flatMap(({ index, name, references }) => {
					const hostNames = new Set([name, ...references.flatMap((ref) => ref.possibleHost ?? [])]);
					for (const line of candidates) {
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
				return { path, marker: marker.evidence, possibleViews };
			});
	});
	const assessment = await agent(
		`${judge(practice)}\nTrace each new presentation to its preview, Check whether each possible host actually renders the view with the preview data.`,
		{
			phase: "Trace previews to the views they render",
			data: { views: uses, previews, changedSwiftFiles: swift.map(([path]) => path) },
			schema: report,
			check: (answer: z.output<typeof report>) => {
				const seen = new Set(answer.views.map(({ index }) => index));
				return seen.size !== answer.views.length || uses.some(({ index }) => !seen.has(index))
					? "Assess each listed view once. Include any additional new views you found in the diff."
					: undefined;
			},
		},
	);
	return assessment.result;
}
