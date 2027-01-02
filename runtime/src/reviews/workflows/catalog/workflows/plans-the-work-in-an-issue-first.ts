import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Open the issue before committing",
	inputs: ["text", "commit", "closes", "mentions", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["text", "commit", "closes", "mentions"] as const;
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

		const commits = evidence.filter((r) => r.receipt.scope === "commit").flatMap((r) => r.pages);
		const times = [...Map.groupBy(commits, (p) => p.path.split(":")[0]).values()].map((group) =>
			Date.parse(group.find((p) => p.path.endsWith(":authoredAt"))?.text ?? ""),
		);
		const earliest = times.length > 0 ? Math.min(...times) : Number.NaN;
		const issues = evidence.flatMap((r) => {
			if (r.receipt.query.op !== "open" || r.receipt.query.item === kit.pin.work) {
				return [];
			}
			const created = Date.parse(r.pages.find((p) => p.path === "createdAt")?.text ?? "");
			return {
				item: r.receipt.query.item,
				openedNoLaterThanFirstCommit:
					Number.isFinite(created) && Number.isFinite(earliest) ? created <= earliest : null,
			};
		});
		return kit.agent(
			"judge",
			`Compare the creation time of each linked issue with the earliest authored commit. If any authored date or the issue date is unknown, the order is unknown. Keep mentions and closing references distinct. Verify the source and the destination before drawing a conclusion. ${JSON.stringify(
				issues,
			)}`,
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
