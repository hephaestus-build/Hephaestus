import type { Method } from "@hephaestus/workflow";

export default (async (kit) => {
	const sources = await kit.sources();
	await kit.check(["approval-at-merge", "hold-at-merge"], {
		label: "Answer the criteria",
		evidence: sources,
		by: kit.model("judge"),
	});
	await kit.check(["open-threads-at-merge"], {
		label: "Count the open threads",
		by: kit.rule(() => {
			const [item] = sources;
			const mergedAt =
				item?.result.state === "opened" ? timeOf(item.result.fields?.mergedAt) : Number.NaN;
			const reads = sources.filter(({ receipt }) => receipt.scope === "comment");
			if (!item || Number.isNaN(mergedAt)) {
				return { inconclusive: true, because: "The time of the merge is not known." };
			}
			if (reads.length === 0 || reads.at(-1)?.receipt.status !== "complete") {
				return { inconclusive: true, because: "Not every comment could be read." };
			}
			const comments = reads.flatMap(({ pages }) => pages);
			const threads = [
				...Map.groupBy(comments, ({ fields, partKey }) => fields?.thread ?? partKey).values(),
			].filter(
				(thread) =>
					// Only a comment at a place of the change opens a thread that somebody can resolve.
					thread.some(({ about }) => about !== undefined) &&
					thread.some(({ writer }) => timeOf(writer?.time) <= mergedAt),
			);
			const unresolved = threads.filter(
				(thread) => !thread.some(({ fields }) => timeOf(fields?.resolvedAt) <= mergedAt),
			);
			return {
				value: unresolved.length,
				total: threads.length,
				because: `${unresolved.length} of ${threads.length} review threads were open at the merge.`,
				searched: [item, ...reads],
			};
		}),
	});
}) satisfies Method;
function timeOf(time: unknown) {
	return typeof time === "string" ? Date.parse(time) : Number.NaN;
}
