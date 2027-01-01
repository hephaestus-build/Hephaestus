import type { WorkNoun } from "@/api/types.gen";
import { formatNumber } from "@/lib/numbers";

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
