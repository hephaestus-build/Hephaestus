/**
 * The color roles in `webapp/src/styles/theme-tokens.css` keep their contrast in both themes. The web
 * app and the extension share the file, so a token that fails here fails on every surface that uses it.
 *
 * Text pairs need 4.5:1 (WCAG 2.2 SC 1.4.3): each `--X` with its `--X-foreground`, and each text tone
 * on the grounds it sits on and, for a status, on the badge that it tints. The words of a page also need
 * it on each gray fill and on the tint of the step that a reader started from. The ring, its halo, chart
 * marks and the edge of a control need 3:1 against those grounds (SC 1.4.11). The ratio is WCAG's relative
 * luminance, from the OKLCH values through linear sRGB, clipped to the sRGB gamut as a browser draws
 * it. Tints are measured over their grounds.
 * Other values with alpha are skipped, because their contrast depends on what is under them.
 * Any other value that the check cannot read, such as a hex color or a missing token, fails it.
 *
 * An email cannot read a token, so the email templates repeat light values as hex codes in `style`
 * attributes. A code there that is not the value of a token in `EMAIL_TOKENS` fails the check too.
 */
import { glob, readFile } from "node:fs/promises";
import path from "node:path";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const TOKEN_FILE = "webapp/src/styles/theme-tokens.css";

const EMAIL_TEMPLATES = "server/application/src/main/resources/templates/email/html/*.html";
/** The light tokens that an email repeats. */
const EMAIL_TOKENS = [
	"background",
	"foreground",
	"muted",
	"muted-foreground",
	"highlight",
] as const;

const GROUNDS = ["background", "card", "popover"] as const;
const TEXT = 4.5;
const NON_TEXT = 3;

/** Text tones that the app sets on a ground with `text-*`. */
const TEXT_TONES = [
	"foreground",
	"muted-foreground",
	"destructive",
	"success",
	"warning",
	"highlight",
] as const;
const TINT_TEXT = {
	"highlight-wash": ["foreground", "muted-foreground", "highlight"],
	"success-wash": ["foreground"],
	"success-pressed": ["success"],
	"success-pressed-hover": ["success"],
	"destructive-pressed": ["destructive"],
	"destructive-pressed-hover": ["destructive"],
} as const;
/** Text tones on an opaque fill: a chip, a code block, a hovered row or a sidebar item. */
const FILL_TONES = ["foreground", "muted-foreground", "highlight"] as const;
const FILLS = ["secondary", "muted", "accent", "sidebar", "sidebar-accent"] as const;
/** The step that a reader started from (`hereFrame` in `LineageStep.tsx`) has this tint as a class, not a token. */
const HERE_TINT = "color-mix(in oklab, var(--primary) 5%, transparent)";
const TINT_SURFACES = Object.entries(TINT_TEXT).flatMap(([tint, tones]) =>
	GROUNDS.map((ground) => ({ tint, ground, tones })),
);
/** A status badge shows a text tone on its own tint (`ui/badge.tsx`). */
const BADGE_TONES = ["destructive", "success", "warning"] as const;
/** A badge can also appear on a selected or hovered row. */
const BADGE_GROUNDS = [...GROUNDS, "accent", "muted"] as const;
const GRAPHICS = [
	"ring",
	"control-edge",
	"chart-1",
	"chart-2",
	"chart-3",
	"chart-4",
	"chart-5",
] as const;
/** Solid buttons keep their label color when the fill changes. */
const BUTTON_FILLS = {
	"primary-hover": "primary-foreground",
	"secondary-hover": "secondary-foreground",
	"destructive-fill": "destructive-foreground",
	"destructive-hover": "destructive-foreground",
} as const;

export type Theme = "light" | "dark";
export interface Pair {
	theme: Theme;
	foreground: string;
	ground: string;
	minimum: number;
	ratio: number;
}

const blockOf = (css: string, selector: string): string => {
	const start = css.indexOf(selector);
	if (start === -1) {
		throw new Error(`${TOKEN_FILE} has no ${selector} block.`);
	}
	const open = css.indexOf("{", start);
	return css.slice(open + 1, css.indexOf("\n}", open));
};

const declarations = (block: string): Map<string, string> =>
	new Map(
		[...block.matchAll(/--(?<name>[a-z0-9-]+):\s*(?<value>[^;]+);/gu)].map((match) => [
			match.groups?.name ?? "",
			(match.groups?.value ?? "").trim(),
		]),
	);

const resolve = (tokens: ReadonlyMap<string, string>, name: string): string | undefined => {
	let value = tokens.get(name);
	for (let depth = 0; value !== undefined && depth < 8; depth += 1) {
		const reference = /^var\(--(?<target>[a-z0-9-]+)\)$/u.exec(value)?.groups?.target;
		if (reference === undefined) {
			return value;
		}
		value = tokens.get(reference);
	}
	return undefined;
};

const clip = (channel: number): number => Math.min(1, Math.max(0, channel));

/** Linear sRGB of an opaque `oklch(L C H)`, or undefined for any other value. */
export function linearSrgb(value: string): readonly [number, number, number] | undefined {
	const match = /^oklch\((?<l>[\d.]+)(?<percent>%?)\s+(?<c>[\d.]+)\s+(?<h>[\d.]+)\)$/u.exec(value);
	if (match?.groups === undefined) {
		return undefined;
	}
	const { l: rawL, percent, c, h } = match.groups;
	const lightness = Number(rawL) / (percent === "%" ? 100 : 1);
	const hue = (Number(h) * Math.PI) / 180;
	const a = Number(c) * Math.cos(hue);
	const b = Number(c) * Math.sin(hue);
	const l = (lightness + 0.3963377774 * a + 0.2158037573 * b) ** 3;
	const m = (lightness - 0.1055613458 * a - 0.0638541728 * b) ** 3;
	const s = (lightness - 0.0894841775 * a - 1.291485548 * b) ** 3;
	return [
		clip(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
		clip(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
		clip(-0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s),
	];
}

const luminance = ([r, g, b]: readonly [number, number, number]): number =>
	0.2126 * r + 0.7152 * g + 0.0722 * b;

function contrastRatio(first: number, second: number): number {
	return (Math.max(first, second) + 0.05) / (Math.min(first, second) + 0.05);
}

export function contrast(first: string, second: string): number | undefined {
	const one = linearSrgb(first);
	const two = linearSrgb(second);
	if (one === undefined || two === undefined) {
		return undefined;
	}
	return contrastRatio(luminance(one), luminance(two));
}

const TINT =
	/^color-mix\(in oklab, var\(--(?<tone>[a-z0-9-]+)\) (?<percent>[\d.]+)%, transparent\)$/u;

const encodeSrgb = (channel: number): number =>
	channel <= 0.0031308 ? channel * 12.92 : 1.055 * channel ** (1 / 2.4) - 0.055;

const decodeSrgb = (channel: number): number =>
	channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;

/** The hex codes in the `style` attributes of an email that are not the light value of an `EMAIL_TOKENS` token. */
export function staleEmailColors(css: string, template: string): string[] {
	const light = declarations(blockOf(css, ":root"));
	const current = new Set(
		EMAIL_TOKENS.map((name) => {
			const color = linearSrgb(resolve(light, name) ?? "");
			if (color === undefined) {
				throw new Error(`${TOKEN_FILE} has no opaque oklch(L C H) value for light ${name}.`);
			}
			const bytes = color.map((channel) => Math.round(encodeSrgb(channel) * 255));
			return `#${bytes.map((byte) => byte.toString(16).padStart(2, "0")).join("")}`;
		}),
	);
	const styles = [...template.toLowerCase().matchAll(/\sstyle="[^"]*"/gu)].join(" ");
	const used = new Set(styles.match(/#[0-9a-f]{3,8}\b/gu));
	return [...used].filter((color) => !current.has(color));
}

function tintLuminance(
	tokens: ReadonlyMap<string, string>,
	tint: string,
	ground: string,
): number | undefined {
	const match = TINT.exec(tint)?.groups;
	const opacity = Number(match?.percent) / 100;
	const layer = linearSrgb(resolve(tokens, match?.tone ?? "") ?? "");
	const base = linearSrgb(resolve(tokens, ground) ?? "");
	if (layer === undefined || base === undefined || !(opacity > 0 && opacity <= 1)) {
		return undefined;
	}
	const composite = (tintChannel: number, baseChannel: number) =>
		decodeSrgb(encodeSrgb(tintChannel) * opacity + encodeSrgb(baseChannel) * (1 - opacity));
	return luminance([
		composite(layer[0], base[0]),
		composite(layer[1], base[1]),
		composite(layer[2], base[2]),
	]);
}

const label = (pair: Pick<Pair, "theme" | "foreground" | "ground">): string =>
	`${pair.theme} ${pair.foreground} on ${pair.ground}`;

export interface Measurement {
	pairs: readonly Pair[];
	/** Pairs below their minimum. */
	failing: readonly Pair[];
	/** Pairs with a value that the check cannot read and that has no alpha. */
	unmeasured: readonly string[];
}

/** `oklch(… / 25%)` and `transparent` depend on what is under them. */
const HAS_ALPHA = /\/\s*[\d.]+%?\s*\)$|^transparent$/u;

/** Foreground, ground and minimum of every pair whose ground is one token without a tint. */
function plainPairs(tokens: ReadonlyMap<string, string>): [string, string, number][] {
	const wanted: [string, string, number][] = [];
	for (const name of tokens.keys()) {
		if (tokens.has(`${name}-foreground`)) {
			wanted.push([`${name}-foreground`, name, TEXT]);
		}
	}
	for (const [fill, foreground] of Object.entries(BUTTON_FILLS)) {
		if (tokens.has(fill)) {
			wanted.push([foreground, fill, TEXT]);
		}
	}
	for (const ground of GROUNDS) {
		wanted.push(
			...TEXT_TONES.map((tone): [string, string, number] => [tone, ground, TEXT]),
			...GRAPHICS.map((mark): [string, string, number] => [mark, ground, NON_TEXT]),
		);
	}
	for (const fill of FILLS) {
		wanted.push(...FILL_TONES.map((tone): [string, string, number] => [tone, fill, TEXT]));
	}
	return wanted;
}

export function measure(css: string): Measurement {
	const light = declarations(blockOf(css, ":root"));
	const dark = declarations(blockOf(css, ".dark {"));
	const pairs: Pair[] = [];
	const unmeasured: string[] = [];
	for (const [theme, themeTokens] of [
		["light", light],
		["dark", dark],
	] as const) {
		const tokens = new Map([...light, ...themeTokens]);
		for (const [foreground, ground, minimum] of plainPairs(tokens)) {
			const front = resolve(tokens, foreground);
			const back = resolve(tokens, ground);
			if ([front, back].some((value) => value !== undefined && HAS_ALPHA.test(value))) {
				continue;
			}
			const ratio = front === undefined || back === undefined ? undefined : contrast(front, back);
			if (ratio === undefined) {
				unmeasured.push(label({ theme, foreground, ground }));
			} else {
				pairs.push({ theme, foreground, ground, minimum, ratio });
			}
		}
		const luminanceOf = (name: string) => {
			const color = linearSrgb(resolve(tokens, name) ?? "");
			return color === undefined ? undefined : luminance(color);
		};
		const add = (
			pair: Omit<Pair, "theme" | "ratio">,
			first: number | undefined,
			second: number | undefined,
		) => {
			if (first === undefined || second === undefined) {
				unmeasured.push(label({ theme, ...pair }));
			} else {
				pairs.push({ theme, ...pair, ratio: contrastRatio(first, second) });
			}
		};
		for (const { tint, ground, tones } of TINT_SURFACES) {
			const surface = tintLuminance(tokens, themeTokens.get(tint) ?? "", ground);
			for (const foreground of tones) {
				const pair = { foreground, ground: `${tint} over ${ground}`, minimum: TEXT };
				add(pair, luminanceOf(foreground), surface);
			}
		}
		for (const ground of GROUNDS) {
			const surface = tintLuminance(tokens, HERE_TINT, ground);
			for (const foreground of FILL_TONES) {
				const pair = { foreground, ground: `the started-here tint over ${ground}`, minimum: TEXT };
				add(pair, luminanceOf(foreground), surface);
			}
		}
		for (const tone of BADGE_TONES) {
			const tint = themeTokens.get(`badge-${tone}`) ?? "";
			for (const ground of BADGE_GROUNDS) {
				const pair = { foreground: tone, ground: `its badge over ${ground}`, minimum: TEXT };
				add(pair, luminanceOf(tone), tintLuminance(tokens, tint, ground));
			}
		}
		for (const ground of GROUNDS) {
			const halo = tintLuminance(tokens, themeTokens.get("focus-halo") ?? "", ground);
			add({ foreground: "focus-halo", ground, minimum: NON_TEXT }, halo, luminanceOf(ground));
		}
	}
	const failing = pairs.filter((pair) => pair.ratio < pair.minimum);
	return { pairs, failing, unmeasured };
}

if (import.meta.main) {
	const css = await readFile(path.join(REPO_ROOT, TOKEN_FILE), "utf8");
	const { pairs, failing, unmeasured } = measure(css);
	if (pairs.length === 0) {
		console.error(`No color pairs found in ${TOKEN_FILE} — this check would pass unchecked.`);
		process.exit(1);
	}
	for (const pair of failing) {
		console.error(
			`${TOKEN_FILE}: ${label(pair)} is ${pair.ratio.toFixed(2)}:1, below ${pair.minimum}:1.`,
		);
	}
	for (const entry of unmeasured) {
		console.error(
			`${TOKEN_FILE}: ${entry} cannot be measured. Use opaque oklch(L C H) colors and color-mix for tints.`,
		);
	}
	let templates = 0;
	let stale = 0;
	for await (const file of glob(EMAIL_TEMPLATES, { cwd: REPO_ROOT })) {
		templates += 1;
		for (const color of staleEmailColors(css, await readFile(path.join(REPO_ROOT, file), "utf8"))) {
			stale += 1;
			console.error(
				`${file}: ${color} is not the light value of ${EMAIL_TOKENS.join(", ")} in ${TOKEN_FILE}.`,
			);
		}
	}
	if (templates === 0) {
		console.error(
			`No email template matches ${EMAIL_TEMPLATES} — this check would pass unchecked.`,
		);
	}
	if (failing.length > 0 || unmeasured.length > 0 || stale > 0 || templates === 0) {
		process.exit(1);
	}
	console.log(
		`All ${pairs.length} color pairs meet their contrast requirements, and ${templates} email templates use the light theme colors.`,
	);
}
