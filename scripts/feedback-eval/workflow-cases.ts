import { z } from "zod";
import type { Reader } from "../../docker/agents/practice-scripts/host/contract.ts";
import type { Json } from "../../docker/agents/practice-scripts/lib/workflow.ts";
import type { CompositionCase, Review } from "./compositions.ts";

const work = z.object({
	text: z.string(),
	results: z.array(z.string()),
	notes: z.array(z.object({ result: z.string(), evidence: z.int(), text: z.string() })),
});
const page = z.object({
	cards: z.array(
		z.object({
			practice: z.string(),
			title: z.string(),
			text: z.string(),
			nextStep: z.string().optional(),
			results: z.array(z.string()),
		}),
	),
});
const nothing = z.object({ nothing: z.literal(true) });

function practicePrompt(key: string) {
	return { key, name: key.replaceAll("-", " "), text: "" };
}

function anchors(result: CompositionCase["results"][number]) {
	return result.problems.flatMap((problem) =>
		problem.citations.map((citation, citationIndex) => ({
			citation,
			citationIndex,
			problemId: problem.id,
		})),
	);
}

export function workReader(item: CompositionCase): Reader {
	const results = item.results.map((result) => {
		let index = 0;
		return {
			id: result.id,
			outcome: "NOT_MET",
			practice: practicePrompt(result.practice),
			reason: result.explanation,
			problems: result.problems.map((problem) => ({
				what: problem.summary,
				why: problem.explanation,
				severity: problem.severity,
				evidence: problem.citations.map(({ path, startLine, endLine }) => {
					const evidenceIndex = index;
					index += 1;
					return {
						index: evidenceIndex,
						path,
						startLine,
						endLine,
						quote: (item.files[path] ?? "")
							.split("\n")
							.slice(startLine - 1, endLine)
							.join("\n"),
					};
				}),
			})),
		};
	});
	return {
		id: "work",
		person: "1",
		place: "WORK",
		results,
		said: item.alreadySaid.map(({ body, deliveredAt }) => ({ text: body, at: deliveredAt })),
	};
}

export function checkWork(item: CompositionCase, answer: Json): string | undefined {
	if (nothing.safeParse(answer).success) {
		return undefined;
	}
	const parsed = work.safeParse(answer);
	const results = new Map(item.results.map((result) => [result.id, result]));
	if (!parsed.success || parsed.data.results.some((id) => !results.has(id))) {
		return "Choose results from this reader.";
	}
	for (const { result: id, evidence } of parsed.data.notes) {
		const result = results.get(id);
		if (
			!parsed.data.results.includes(id) ||
			result === undefined ||
			anchors(result)[evidence]?.citation.anchorable !== true
		) {
			return "Choose notes.evidence on a changed line of a selected result.";
		}
	}
	return undefined;
}

export function workReview(item: CompositionCase, answer: Json): Review {
	const parsed = work.safeParse(answer).data;
	return {
		decisions: item.results.map(({ id }) => ({
			resultId: id,
			disposition: parsed?.results.includes(id) === true ? "RAISE" : "BELOW_BAR",
		})),
		summary: parsed === undefined ? null : { body: parsed.text, basedOn: parsed.results },
		inline:
			parsed?.notes.flatMap(({ result: id, evidence, text }) => {
				const result = item.results.find(({ id: key }) => id === key);
				const anchor = result && anchors(result)[evidence];
				return anchor
					? [
							{
								body: text,
								basedOn: [id],
								anchor: { problemId: anchor.problemId, citationIndex: anchor.citationIndex },
							},
						]
					: [];
			}) ?? [],
	};
}

export function pageReader(item: CompositionCase, support: number): Reader {
	const reader = workReader(item);
	return {
		...reader,
		id: "page",
		place: "PAGE",
		results: support < 2 ? [] : reader.results,
	};
}

export function checkPage(reader: Reader, answer: Json): string | undefined {
	if (nothing.safeParse(answer).success) {
		return undefined;
	}
	const parsed = page.safeParse(answer);
	const results = new Map(
		reader.results.flatMap((value) => {
			const result = z
				.object({ id: z.string(), practice: z.object({ key: z.string() }) })
				.safeParse(value).data;
			return result === undefined ? [] : [[result.id, result.practice.key] as const];
		}),
	);
	if (
		!parsed.success ||
		parsed.data.cards.some((card) => card.results.some((id) => results.get(id) !== card.practice))
	) {
		return "Choose results from this reader's practice.";
	}
	return undefined;
}

export function pageReview(item: CompositionCase, answer: Json) {
	const cards = page.safeParse(answer).data?.cards;
	return {
		feedback: [...new Set(item.results.map(({ practice }) => practice))].map((slug) => {
			const card = cards?.find(({ practice }) => practice === slug);
			return {
				destination: "PRACTICE_PAGE",
				practiceSlug: slug,
				action: card ? "NEW" : "WITHHOLD",
				...(card && { body: card.text, nextStep: card.nextStep }),
			};
		}),
	};
}
