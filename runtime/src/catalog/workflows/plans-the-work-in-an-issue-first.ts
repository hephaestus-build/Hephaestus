import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Open the issue before committing",
	inputs: ["record", "commits", "issues", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["record", "commits", "issues"] as const;
	const evidence: Read[] = [];
	const missing: Read["receipt"]["omitted"][number][] = [];
	for (const scope of scopes) {
		let cursor: string | undefined;
		const seen = new Set<string>();
		for (;;) {
			const part = await kit.open({
				item: kit.pin.work,
				part: scope,
				...(cursor === undefined ? {} : { cursor }),
			});
			evidence.push(part);
			if (
				part.result.state === "opened" &&
				part.result.cursor === undefined &&
				part.result.gap === undefined &&
				part.receipt.matches === part.pages.length
			) {
				break;
			}
			cursor = part.receipt.cursor;
			if (
				part.receipt.matches > part.pages.length ||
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

		const pages = (scope: string) =>
			evidence.filter((r) => r.receipt.scope === scope).flatMap((r) => r.pages);
		const linked = parse(pages("issues")[0]?.text ?? "");
		const commits = pages("commits").map((p) => parse(p.text));
		if (!linked || !Array.isArray(linked.items) || commits.some((c) => !c)) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}

		const dated = commits.map((commit) => ({
			commit,
			time: typeof commit?.authoredAt === "string" ? Date.parse(commit.authoredAt) : Number.NaN,
		}));
		const undated = dated.filter((item) => !Number.isFinite(item.time));
		const earliest = undated.length > 0 ? undefined : dated.toSorted((a, b) => a.time - b.time)[0];
		const items = linked.items.map((item: unknown, index: number) => {
			const opened =
				object(item) && typeof item.createdAt === "string"
					? Date.parse(item.createdAt)
					: Number.NaN;
			return {
				index,
				openedNoLaterThanFirstCommit:
					earliest && Number.isFinite(opened) ? opened <= earliest.time : null,
			};
		});
		const facts = {
			firstCommit: earliest?.commit?.sha ?? null,
			items,
			commitsWithoutAuthorDate: undated.map((d) => d.commit?.sha),
			unresolved: linked.unresolved,
			otherRepositories: linked.otherRepositories,
		};

		return kit.agent(
			"judge",
			`Identify the issue this change implements. Compare its creation date with the first authored commit. Keep unresolved links and other repositories distinct. An unknown date cannot prove the order.` +
				`\n${JSON.stringify(facts)}`,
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

function object(value: unknown): value is Record<string, unknown> {
	return value !== null && typeof value === "object" && !Array.isArray(value);
}
function parse(text: string) {
	try {
		const value: unknown = JSON.parse(text);
		return object(value) ? value : undefined;
	} catch {
		return null;
	}
}
