import { displayHost } from "@/domain/integrations/tools";
import {
	refKey,
	type Fact,
	type PlaceReference,
	type ProviderReference,
	type Visible,
} from "@/domain/items/item-reference";
import {
	isAvailableReference,
	isRemovedReference,
	isVisibleReference,
} from "@/domain/navigation/reference-visibility";
import { asDate, formatDate, formatTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { formatNumber } from "@/lib/numbers";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { channelName } from "./channel-name";
import { presentation } from "./presentation";

export const refLevels = [
	"mark",
	"number",
	"short",
	"named",
	"placed",
	"rich",
	"preview",
	"evidence",
] as const;
export type RefLevel = (typeof refLevels)[number];
export type RefTarget = ProviderReference | "loading";
export type VisibleRef = Visible & { place?: PlaceReference };
export type NumberedRef = VisibleRef & { nativeLabel: `${"#" | "!" | "&" | "%"}${bigint}` };

export interface EvidenceFacts {
	kind: "diff" | "comment" | "message" | "passage" | "board" | "log";
	text: string;
	location?: string;
	quote?: string;
	replies?: { count: number; at?: Date };
	diff?: {
		text: string;
		location?: string;
		selection?: { side: "OLD" | "NEW"; startLine: number; endLine: number };
	};
}

export interface RefFacts {
	people?: readonly { role: Fact; person: ProviderReference }[];
	checks?: readonly ProviderReference[];
	labels?: readonly ProviderReference[];
	/** When the activity took place. An observed lifecycle has its own timestamp. */
	at?: Date;
	evidence?: EvidenceFacts;
}

export type RefProps = {
	/** Turn off the preview and navigation inside a link, a control or a tooltip. */
	interactive?: boolean;
	/** Open the work in this view. The preview keeps the separate link to the tool. */
	onOpen?: (to: VisibleRef) => void;
} & (
	| { to: RefTarget; level?: Exclude<RefLevel, "number" | "evidence">; facts?: RefFacts }
	| { to: NumberedRef; level: "number"; facts?: RefFacts }
	| {
			to: VisibleRef;
			level: "evidence";
			facts: RefFacts & { evidence: NonNullable<RefFacts["evidence"]> };
	  }
);

export function isNumbered(to: RefTarget): to is NumberedRef {
	return to !== "loading" && isVisibleReference(to) && /^[#!&%]\d+$/u.test(to.nativeLabel ?? "");
}

/** For a dynamic ladder. A missing number or excerpt is a gap, never a made-up replacement. */
export function refProps(to: RefTarget, level: RefLevel, facts?: RefFacts): RefProps | undefined {
	if (level === "number") {
		return isNumbered(to) ? { to, level, facts } : undefined;
	}
	if (level === "evidence") {
		const evidence = facts?.evidence;
		return to !== "loading" && isAvailableReference(to) && evidence && hasText(evidence.text.trim())
			? { to, level, facts: { ...facts, evidence } }
			: undefined;
	}
	return { to, level, facts };
}

export function supportsLevel(to: RefTarget, level: RefLevel, facts?: RefFacts) {
	return refProps(to, level, facts) !== undefined;
}

export const unavailableText = "Work unavailable";
export const loadingText = "Loading…";

export function placeName(to: VisibleRef) {
	const { place } = to;
	if (place !== undefined && !isVisibleReference(place)) {
		return;
	}
	return channelName(
		place?.kind,
		firstNonBlank(place?.path, place?.nativeLabel, place?.title, to.path),
	);
}

/** The path of the work in its tool. A hidden place also hides the path, because the path can name that place. */
export function pathText(to: VisibleRef) {
	return to.place !== undefined && !isVisibleReference(to.place) ? undefined : to.path;
}

function names(to: VisibleRef) {
	const fallbackPath = pathText(to);
	const path = placeName(to);
	const explicit = channelName(to.kind, firstNonBlank(to.nativeLabel, to.title, fallbackPath));
	const local = explicit ?? capitalise(to.noun.one);
	const title = channelName(to.kind, firstNonBlank(to.title)) ?? local;
	const place = path === title || path === local ? undefined : path;
	const numbered = isNumbered(to);
	const named = title === local ? title : `${title} ${local}`;
	const anonymous = explicit === undefined && hasText(place);
	const brief = anonymous ? `${local} in ${place}` : local;
	const short = numbered ? `${place?.split("/").at(-1) ?? ""}${local}` : brief;
	const qualified = numbered ? `${place ?? ""}${local}` : join(local, place);
	const source = to.origin.name;
	const host = displayHost(to.origin.provider, to.origin.host);
	const placed = join(named, place, source === named ? undefined : source, host);
	return { local, title, place, named, short, qualified, source, host, placed, anonymous };
}

function join(...values: (string | undefined)[]) {
	return values.filter(Boolean).join(" · ");
}

export function nativeText(to: VisibleRef) {
	const { local, qualified, anonymous, short } = names(to);
	if (anonymous) {
		return address(to.url)?.href ?? short;
	}
	return isNumbered(to) ? qualified : local;
}

/** One scope belongs to one workspace. Index visible spellings once, including rows hidden by a limit. */
export function referenceScope(items: readonly ProviderReference[]) {
	const byName = new Map<string, Set<string>>();
	const byMark = new Map<ReturnType<typeof presentation>["icon"], Set<string>>();
	for (const to of items) {
		if (!isVisibleReference(to)) {
			continue;
		}
		const key = refKey(to);
		const { title, local, named, short, qualified, placed, host } = names(to);
		for (const name of [title, local, short, qualified, join(qualified, host), named, placed]) {
			const ids = byName.get(name) ?? new Set<string>();
			ids.add(key);
			byName.set(name, ids);
		}
		const glyph = presentation(to).icon;
		const ids = byMark.get(glyph) ?? new Set<string>();
		ids.add(key);
		byMark.set(glyph, ids);
	}
	return { items, byName, byMark };
}

export type RefIndex = ReturnType<typeof referenceScope>;
export const emptyScope = referenceScope([]);

function collides(ids: Set<string> | undefined, key: string) {
	return ids !== undefined && (ids.size > 1 || !ids.has(key));
}

function disambiguate(ids: Set<string> | undefined, key: string) {
	if (!ids || !collides(ids, key)) {
		return;
	}
	const position = [...ids].indexOf(key);
	if (position === -1) {
		return "Ambiguous reference";
	}
	return `${formatNumber(position + 1)} of ${formatNumber(ids.size)}`;
}

/** Keep short, qualified mentions in the line of prose, even across hosts. */
function spelling(to: VisibleRef, level: RefLevel, scope: RefIndex) {
	const { local, title, named, short, qualified, place, source, host, placed, anonymous } =
		names(to);
	const key = refKey(to);
	const conflicts = (name: string) => collides(scope.byName.get(name), key);
	const ordinal = disambiguate(scope.byName.get(placed), key);
	const compact =
		level === "number" || level === "mark" || level === "short" || (level === "named" && anonymous);
	const expanded = !compact && level !== "named";
	let label = title;
	if (compact) {
		label = short;
		if (level !== "short" && isNumbered(to) && !conflicts(local)) {
			label = local;
		} else if (conflicts(label)) {
			label = qualified;
		}
	}
	const collision = compact ? conflicts(label) : conflicts(named);
	const withHost = join(label, host);
	const hostEnough = compact && collision && hasText(host) && !conflicts(withHost);
	const needsOrigin = ordinal !== undefined || (collision && !hostEnough);
	const full = expanded || needsOrigin;
	if (full) {
		label = title;
	}
	const suffix = (!compact || full) && title !== local ? local : undefined;
	const path = full ? place : undefined;
	const tool = full && source !== named ? source : undefined;
	const server = full || hostEnough ? host : undefined;
	const heading = suffix === undefined ? label : `${label} ${suffix}`;
	const text = join(heading, path, tool, server, ordinal);
	const extra = join(
		compact && !full && title !== local ? title : undefined,
		!full && hasText(place) && !label.includes(place) ? place : undefined,
		full || source === label ? undefined : source,
		server === undefined ? host : undefined,
	);
	return { label, suffix, path, tool, server, ordinal, needsOrigin, expanded, text, extra, placed };
}

/** The traits that a reference names in its own text. */
export const NOTICE_TRAITS: readonly string[] = ["DISCONNECTED", "MOVED", "RENAMED"];

export function describeRef(to: VisibleRef, level: RefLevel, scope: RefIndex) {
	const words = spelling(to, level, scope);
	const visual = presentation(to);
	const removed = isRemovedReference(to);
	const status = visual.label;
	const disconnected = to.traits?.some((trait) => trait.code === "DISCONNECTED") ?? false;
	const traits = to.traits?.filter((trait) => trait.name !== status) ?? [];
	const notices = traits.filter((trait) => NOTICE_TRAITS.includes(trait.code));
	const active = words.ordinal === undefined && !removed && !disconnected;
	const mark = level === "mark" && active && !collides(scope.byMark.get(visual.icon), refKey(to));
	const note = join(removed ? status : undefined, ...notices.map((trait) => trait.name));
	const text = join(words.text, note);
	const otherTraits = traits.filter((trait) => !notices.includes(trait)).map((trait) => trait.name);
	const glyphLabel = join(capitalise(to.noun.one), removed ? undefined : status, ...otherTraits);
	const accessible = join(
		mark ? join(words.placed, note) : text,
		capitalise(to.noun.one),
		mark ? undefined : words.extra,
		removed ? undefined : status,
		...otherTraits,
	);
	return {
		...words,
		glyphLabel,
		to,
		visual,
		mark,
		note,
		removed,
		traits: otherTraits,
		status,
		active,
		href: active ? address(to.url)?.href : undefined,
		text: mark ? accessible : text,
		accessible,
	};
}

export type Description = ReturnType<typeof describeRef>;

export interface Detail {
	text: string;
	kind: "state" | "trait" | "person" | "check" | "label" | "time";
	to?: VisibleRef;
}

export function richDetails(ref: Description, facts?: RefFacts) {
	const details: Detail[] = [];
	if (!ref.removed && hasText(ref.status)) {
		details.push({ kind: "state", text: ref.status });
	}
	for (const text of ref.traits) {
		details.push({ kind: "trait", text });
	}
	const people = facts?.people ?? [];
	const checks = ref.removed ? [] : (facts?.checks ?? []);
	const labels = facts?.labels ?? [];
	const scope = referenceScope([...people.map(({ person }) => person), ...checks, ...labels]);
	for (const { role, person } of people) {
		if (isVisibleReference(person)) {
			const name = describeRef(person, "named", scope).text;
			details.push({ kind: "person", text: `${role.name} ${name}`, to: person });
		} else {
			details.push({ kind: "person", text: `${role.name} unavailable` });
		}
	}
	for (const check of checks) {
		if (isVisibleReference(check)) {
			const description = describeRef(check, "named", scope);
			details.push({
				kind: "check",
				text: join(description.text, description.removed ? undefined : description.status),
				to: check,
			});
		} else {
			details.push({ kind: "check", text: unavailableText });
		}
	}
	for (const label of labels) {
		if (isVisibleReference(label)) {
			details.push({ kind: "label", text: describeRef(label, "named", scope).text, to: label });
		}
	}
	const at = asDate(facts?.at);
	const observed = ref.removed ? undefined : asDate(ref.to.state?.observedAt);
	if (at) {
		details.push({ kind: "time", text: `${formatDate(at)}, ${formatTime(at)}` });
	}
	if (observed) {
		details.push({
			kind: "time",
			text: `Observed ${formatDate(observed)}, ${formatTime(observed)}`,
		});
	}
	return details;
}

export function describeText(
	to: RefTarget,
	level: RefLevel,
	facts: RefFacts | undefined,
	scope: RefIndex,
) {
	if (to === "loading") {
		return loadingText;
	}
	if (!isVisibleReference(to)) {
		return unavailableText;
	}
	const ref = describeRef(to, level, scope);
	if (level === "evidence") {
		if (!supportsLevel(to, level, facts)) {
			return "Excerpt unavailable";
		}
		return join(ref.text, facts?.evidence?.location, facts?.evidence?.text);
	}
	return level === "rich" || level === "preview"
		? join(ref.text, ...richDetails(ref, facts).map((detail) => detail.text))
		: ref.text;
}

export function refText(
	to: RefTarget,
	level: RefLevel = "short",
	facts?: RefFacts,
	peers: readonly ProviderReference[] = [],
) {
	return describeText(to, level, facts, referenceScope(peers));
}
