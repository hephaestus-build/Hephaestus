import type { WorkNoun, ProviderOrigin } from "@/api/types.gen";
import { workNames } from "@/lib/item-kinds";
import {
	isAvailableReference,
	isVisibleReference,
	type Fact,
	type ProviderReference,
} from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { andList, hasText } from "@/lib/text";
import {
	describeText,
	isNumbered,
	placeName,
	referenceScope,
	refKey,
	unavailableText,
	type NumberedRef,
	type RefFacts,
	type RefIndex,
} from "./ladder";

type InlineLevel = "number" | "short" | "named" | "placed";

export type RefGroupProps = {
	limit?: number;
	interactive?: boolean;
} & (
	| {
			items: readonly ProviderReference[];
			variant?: "list";
			level?: Exclude<InlineLevel, "number">;
	  }
	| { items: readonly NumberedRef[]; variant?: "list"; level: "number" }
	| { items: readonly ProviderReference[]; variant: "count" | "stack"; level?: never }
);

export function countable(noun: WorkNoun) {
	return noun.one === "work" && noun.many === "work"
		? { one: "piece of work", many: "pieces of work" }
		: noun;
}

export function count(n: number, noun: WorkNoun) {
	const { one, many } = countable(noun);
	return `${formatNumber(n)} ${n === 1 ? one : many}`;
}

/** Keep an explicit pronunciation for an acronym the descriptor reads as a word. */
export function article(noun: WorkNoun, pronunciation?: "a" | "an") {
	const { one } = countable(noun);
	const initials = /^[A-Z]{2,}\b/u.test(one);
	const vowelSound = initials
		? /^[AEFHILMNORSX]/u.test(one)
		: /^(?:[aeio]|u(?!ser|se|ni[ftv])|honest|honor|hour|heir)/iu.test(one);
	return `${pronunciation ?? (vowelSound ? "an" : "a")} ${one}`;
}

export function groupCount(items: readonly ProviderReference[]) {
	const sources = new Map<string, { origin: ProviderOrigin; kinds: Map<string, WorkNoun[]> }>();
	let unavailable = false;
	for (const item of items) {
		if (!isVisibleReference(item)) {
			unavailable = true;
			continue;
		}
		const { origin, kind, noun } = item;
		const key = JSON.stringify([origin.provider, origin.sourceKey, origin.host]);
		const source = sources.get(key) ?? { origin, kinds: new Map<string, WorkNoun[]>() };
		const nouns = source.kinds.get(kind) ?? [];
		nouns.push(noun);
		source.kinds.set(kind, nouns);
		sources.set(key, source);
	}
	const groups = [...sources.values()];
	const counts = groups.map(({ origin, kinds }) => {
		const text = andList.format(
			Array.from(kinds, ([key, nouns]) =>
				count(nouns.length, workNames(nouns.map((name) => ({ key, name })))),
			),
		);
		if (groups.length === 1) {
			return text;
		}
		const peers = groups.filter((other) => other.origin.name === origin.name);
		if (peers.length === 1) {
			return `${text} on ${origin.name}`;
		}
		const sameHost = peers.filter((other) => other.origin.host === origin.host);
		const label = origin.host ?? origin.name;
		const position = sameHost.findIndex((other) => other.origin === origin) + 1;
		return sameHost.length > 1 ? `${text} on ${label} (${position})` : `${text} on ${label}`;
	});
	if (unavailable) {
		counts.push(unavailableText);
	}
	return andList.format(counts);
}

type ListPart =
	| string
	| { to: ProviderReference }
	| { rest: readonly ProviderReference[]; text: string };

export function groupList({ items, limit, variant }: RefGroupProps) {
	const n = limit ?? (variant === "stack" ? 4 : items.length);
	const size = Number.isFinite(n) ? Math.max(0, Math.trunc(n)) : items.length;
	const shown = items.slice(0, size);
	const rest = items.slice(size);
	const elements = shown.map((_, index) => String(index));
	if (rest.length > 0) {
		elements.push("rest");
	}
	const parts = andList.formatToParts(elements).map<ListPart>(({ type, value }) => {
		if (type === "literal") {
			return value;
		}
		const to = shown[Number(value)];
		return to === undefined ? { rest, text: `${formatNumber(rest.length)} more` } : { to };
	});
	return { shown, rest, parts };
}

export function groupText(props: RefGroupProps, scope: RefIndex) {
	if (props.variant === "count") {
		return groupCount(props.items);
	}
	if (props.variant === "stack") {
		return andList.format(props.items.map((to) => describeText(to, "named", undefined, scope)));
	}
	return groupList(props)
		.parts.map((part) => {
			if (typeof part === "string") {
				return part;
			}
			return "to" in part
				? describeText(part.to, props.level ?? "short", undefined, scope)
				: part.text;
		})
		.join("");
}

export function mention(
	...[to, level, facts]:
		| [to: ProviderReference, level?: Exclude<InlineLevel, "number">, facts?: RefFacts]
		| [to: NumberedRef, level: "number", facts?: RefFacts]
) {
	return { type: "mention", to, level, facts } as const;
}

export function group(
	items: readonly ProviderReference[],
	options?:
		| { level?: Exclude<InlineLevel, "number">; variant?: "list"; limit?: number }
		| { variant: "count" | "stack"; limit?: number },
): GroupPart;
export function group(
	items: readonly NumberedRef[],
	options: { level: "number"; variant?: "list"; limit?: number },
): GroupPart;
export function group(
	items: readonly ProviderReference[],
	options: { level?: InlineLevel; variant?: "list" | "count" | "stack"; limit?: number } = {},
): GroupPart {
	const { level, variant, limit } = options;
	if (variant === "count" || variant === "stack") {
		return { type: "group", props: { items, variant, limit } };
	}
	if (level === "number" && items.every(isNumbered)) {
		return { type: "group", props: { items, level, limit } };
	}
	return { type: "group", props: { items, level: level === "number" ? "short" : level, limit } };
}

interface GroupPart {
	type: "group";
	props: RefGroupProps;
}
type Mention = ReturnType<typeof mention>;
export type SentencePart = string | ProviderReference | Mention | GroupPart;

/** A single stream of words, references and punctuation for the page and the plain writer. */
export function sentence(...parts: SentencePart[]) {
	return parts;
}

/** The descriptor supplies a past-tense verb for this event, independent of the current lifecycle. */
export function activity(actor: ProviderReference, verb: Fact, target: ProviderReference) {
	if (!isVisibleReference(target) || !isVisibleReference(actor)) {
		return sentence(unavailableText);
	}
	const place =
		isAvailableReference(target.place) && hasText(placeName(target)) ? ["in", target.place] : [];
	if (!hasText(target.nativeLabel) && hasText(target.title)) {
		return sentence(actor, verb.name, "“", target, "”", ...place);
	}
	if (place.length > 0 && hasText(target.nativeLabel)) {
		const work = isNumbered(target) ? mention(target, "number") : mention(target, "short");
		return sentence(actor, verb.name, work, ...place);
	}
	return sentence(actor, verb.name, target);
}

/** Pass the pending checks from the read, without inferring their state from another revision. */
export function waitingFor(checks: readonly ProviderReference[], target: ProviderReference) {
	if (!isVisibleReference(target) || checks.some((check) => !isVisibleReference(check))) {
		return sentence(unavailableText);
	}
	if (checks.length === 0) {
		return sentence();
	}
	return sentence(
		"Waiting for",
		group(checks, { variant: "count" }),
		"on",
		isNumbered(target) ? mention(target, "number") : target,
	);
}

export function planSentence(parts: readonly SentencePart[]) {
	const items: ProviderReference[] = [];
	const repeated = new Set<string>();
	const seen = new Set<string>();
	for (const part of parts) {
		if (typeof part === "string") {
			continue;
		}
		if ("type" in part && part.type === "group") {
			items.push(...part.props.items);
			continue;
		}
		const to = "type" in part ? part.to : part;
		items.push(to);
		if (isVisibleReference(to)) {
			const key = refKey(to);
			if (seen.has(key)) {
				repeated.add(key);
			}
			seen.add(key);
		}
	}
	const stream: (string | Mention | GroupPart)[] = [];
	for (const part of parts) {
		if (
			part === "" ||
			(typeof part !== "string" &&
				"type" in part &&
				part.type === "group" &&
				part.props.items.length === 0)
		) {
			continue;
		}
		const previous = stream.at(-1);
		if (
			previous !== undefined &&
			!(typeof previous === "string" && /[\s(“[]$/u.test(previous)) &&
			!(typeof part === "string" && /^(?:[\s.,?’”…)\]]|!(?!\d))/u.test(part))
		) {
			stream.push(" ");
		}
		if (typeof part === "string" || "type" in part) {
			stream.push(part);
			if (typeof part !== "string" && part.type === "mention" && isVisibleReference(part.to)) {
				repeated.delete(refKey(part.to));
			}
		} else {
			const first = isVisibleReference(part) && repeated.delete(refKey(part));
			stream.push(mention(part, first ? "named" : "short"));
		}
	}
	return { items, stream };
}

/** For client text slots. Server comments, mail, exports and Slack must resolve their own authorized facts. */
export function writeSentence(
	parts: readonly SentencePart[],
	peers: readonly ProviderReference[] = [],
) {
	const { items, stream } = planSentence(parts);
	const scope = referenceScope([...peers, ...items]);
	return stream
		.map((part) => {
			if (typeof part === "string") {
				return part;
			}
			if (part.type === "group") {
				return groupText(part.props, scope);
			}
			return describeText(part.to, part.level ?? "short", part.facts, scope);
		})
		.join("");
}
