import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Track deferred review requests",
	inputs: ["text", "comment", "review", "closes", "mentions", "changed_file", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["text", "comment", "review", "closes", "mentions", "changed_file"] as const;
	const evidence: Read[] = [];
	const missing: Read["receipt"]["omitted"][number][] = [];
	for (const scope of scopes) {
		let cursor: string | undefined;
		const seen = new Set<string>();
		for (;;) {
			const at = cursor === undefined ? {} : { cursor };
			const part =
				scope === "closes" || scope === "mentions"
					? await kit.follow({ item: kit.pin.work, relation: scope, ...at })
					: await kit.open({ item: kit.pin.work, partType: scope, ...at });
			evidence.push(part);
			for (const link of part.result.state === "candidates" ? part.result.items : []) {
				if (link.version === undefined || link.version === "") {
					missing.push({ reason: "INCOMPLETE" });
					break;
				}
				const opened = await kit.open({
					item: link.item,
					// A relation ends at an item. Its text is what a person wrote there.
					partType: link.partType ?? "text",
					partKey: link.partKey,
					version: link.version,
				});
				evidence.push(opened);
				if (opened.receipt.status !== "complete") {
					missing.push(...opened.receipt.omitted);
				}
			}
			if (part.receipt.status === "complete") {
				break;
			}
			cursor = part.receipt.cursor;
			if (
				(part.result.state !== "candidates" && part.receipt.matches > part.pages.length) ||
				cursor === undefined ||
				seen.has(cursor) ||
				evidence.length >= 128
			) {
				missing.push(...part.receipt.omitted);
				break;
			}
			seen.add(cursor);
		}
	}
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		return kit.agent(
			"judge",
			"Trace each substantive request through the discussion and the change. Check each deferred request for a tracked follow-up or a waiver. Read the linked issue records to verify what the follow-up covers.",
			{
				label: meta.name,
				role: "judge",
				target,
				schema: kit.answer,
				evidence,
				tools: { allow: ["open", "search", "follow"] },
			},
		);
	});
}) satisfies Workflow;
