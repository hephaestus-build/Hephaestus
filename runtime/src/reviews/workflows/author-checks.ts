import { answered, pinnedRead, subjects as subjectList } from "#src/platform/runtime/schema.ts";
import type {
	ByCode,
	ByModel,
	CheckKit,
	Combine,
	Conclusion,
	Criterion,
	EarlierFinding,
	Source,
	Subject,
} from "#src/reviews/workflows/contract/checks.ts";
import type { PartType, SubjectType } from "#src/reviews/workflows/contract/items.ts";
import type { PinnedRead, Read, ReadName, Some } from "#src/reviews/workflows/contract/kit.ts";

/** What a model request shows, by address. The host holds the pages themselves. */
export const refs = (reads: readonly Read[] = []) =>
	reads.map((r) => ({
		receipt: r.receipt.id,
		pages: r.pages.map(({ id, from, to }) => ({ id, from, to })),
	}));
interface Bridge {
	criteria: readonly Criterion[];
	reads: readonly Source[];
	names: Partial<Record<PartType, string>>;
	earlier: readonly EarlierFinding[];
	item: string;
	call: (op: string, fields: object) => Promise<unknown>;
	named: <T>(name: string, run: () => Promise<T>) => Promise<T>;
}
interface Options {
	subjects?: readonly Subject[];
	evidence?: readonly Read[];
	applies?: (subject: Subject, criterion: string) => string | undefined;
	combine?: Combine;
	by: ByModel | ByCode;
}

/** The part of the kit that answers criteria. Publishing adds the name of the step as the last argument. */
export function checksOf({ criteria, reads, names, earlier, item, call, named }: Bridge) {
	const lists = new Map<SubjectType | undefined, Promise<Subject[]>>();
	async function subjectsOf(type?: SubjectType) {
		let pending = lists.get(type);
		if (!pending) {
			pending = (async () => subjectList.parse(await call("subjects", { type })))();
			lists.set(type, pending);
		}
		return pending;
	}
	async function all<K extends ReadName>(site: string, op: K, query: object) {
		const own: PinnedRead<K>[] = [];
		const seen = new Set<string>();
		let cursor: string | undefined;
		do {
			const next = { ...query, op, ...(cursor === undefined ? {} : { cursor }) };
			const read = await named(site, async () =>
				pinnedRead(op).parse(await call(op, { query: next })),
			);
			own.push(read);
			cursor = read.receipt.status === "complete" ? undefined : read.receipt.cursor;
			if (cursor !== undefined && seen.has(cursor)) {
				break;
			}
			seen.add(cursor ?? "");
		} while (cursor !== undefined);
		return own;
	}
	async function members(site: string, index: readonly PinnedRead[]) {
		const found: PinnedRead[] = [];
		for (const { result } of index) {
			for (const one of result.state === "candidates" ? result.items : []) {
				const { part, member, version } = one;
				found.push(...(await all(site, "open", { item: one.item, part, member, version })));
			}
		}
		return found;
	}
	async function sources(site = "sources") {
		const found: PinnedRead[] = [];
		for (const source of reads) {
			if ("relation" in source) {
				const { relation } = source;
				const linked = await all(site, "follow", { item, part: names.text, relation });
				found.push(...linked, ...(await members(site, linked)));
				continue;
			}
			const part = names[source.partType];
			if (source.partType === "changed_file") {
				// A diff is read file by file, because the whole of it can be too large for one answer.
				const listed = await all(site, "search", { item, part, text: "" });
				found.push(...listed, ...(await members(site, listed)));
			} else {
				found.push(...(await all(site, "open", { item, part })));
			}
		}
		return found;
	}
	async function check(keys: Some<string>, options: Options, site = "") {
		return named(site, async () => {
			const { by, applies, evidence, combine } = options;
			const chosen = options.subjects?.map(({ id }) => id);
			const pairs: { subject: Subject; criterion: Criterion }[] = [];
			for (const criterion of criteria.filter(({ key }) => keys.includes(key))) {
				for (const subject of await subjectsOf(criterion.subject)) {
					if (chosen?.includes(subject.id) ?? true) {
						pairs.push({ subject, criterion });
					}
				}
			}
			const excluded = pairs.flatMap(({ subject, criterion }) => {
				const because = applies?.(subject, criterion.key);
				return because === undefined
					? []
					: [{ subject: subject.id, criterion: criterion.key, because }];
			});
			const open = pairs.filter(
				({ subject, criterion }) =>
					!excluded.some((one) => one.subject === subject.id && one.criterion === criterion.key),
			);
			const answers = answered.parse(
				await call("check", {
					criteria: keys,
					subjects: chosen,
					evidence: refs(evidence),
					excluded,
					combine,
					by: by.by === "MODEL" ? by : await told(by, open),
				}),
			);
			return answers.map((answer) => ({
				...answer,
				subject: pairs.find(({ subject }) => subject.id === answer.subject)?.subject,
			}));
		});
	}
	const own = {
		criteria,
		sources,
		subjects: async (type: SubjectType, site = "subjects") =>
			named(site, async () => subjectsOf(type)),
		check,
		earlier,
		finding: async ({ about, searched, ...rest }: Conclusion, site = "finding") =>
			named(site, async () =>
				call("finding", {
					finding: {
						...rest,
						about: about?.id,
						searched: searched?.map(({ receipt }) => receipt.id),
					},
				}),
			),
		model: (role: string, options?: object) => ({ by: "MODEL", role, ...options }),
		rule: (answer: ByCode["answer"]) => ({ by: "RULE", answer }),
		tool: (name: string, version: string, answer: ByCode["answer"]) => ({
			by: "TOOL",
			name,
			version,
			answer,
		}),
	};
	// The criteria of a version give the types of its method. Here they are data, so the two meet in one cast.
	return own as unknown as Pick<CheckKit, keyof typeof own>;
}
async function told(
	{ by, name, version, answer }: ByCode,
	pairs: readonly { subject: Subject; criterion: Criterion }[],
) {
	const said = [];
	for (const { subject, criterion } of pairs) {
		const { searched, ...rest } = await answer(subject, criterion);
		said.push({
			...rest,
			searched: searched?.map(({ receipt }) => receipt.id),
			subject: subject.id,
			criterion: criterion.key,
		});
	}
	return { by, name, version, told: said };
}
