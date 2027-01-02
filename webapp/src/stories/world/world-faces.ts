/**
 * A drawn face for each account that has a picture: generated here, so no story loads a picture
 * from a server and none shows a real person. An automated account gets a drawn machine.
 */
const BACKGROUNDS = [
	"#dbeafe",
	"#fde68a",
	"#d1fae5",
	"#fbcfe8",
	"#e9d5ff",
	"#fed7aa",
	"#cffafe",
	"#e2e8f0",
];
const FACES = ["#f6d3b3", "#e8b98f", "#c98f62", "#9a6642", "#6b4428"];
const HAIR = ["#1f2937", "#4b2e1e", "#8a5a2b", "#c9a227", "#9ca3af", "#b4472e"];
const SHIRTS = ["#2563eb", "#059669", "#d97706", "#7c3aed", "#db2777", "#0f766e", "#475569"];
const HAIR_SHAPES = [
	"M18 27c0-12 6-18 14-18s14 6 14 18c-3-7-8-10-14-10s-11 3-14 10z",
	"M17 30c-2-14 5-22 15-22s17 8 15 22c-2-8-5-12-8-13-4 3-10 4-16 3-3 2-5 5-6 10z",
	"M19 24c1-9 6-14 13-14s12 5 13 14c-4-4-8-6-13-6s-9 2-13 6z",
	"M16 40c-3-18 4-31 16-31s19 13 16 31c-1-9-3-15-5-18-6 2-14 2-22 0-2 3-4 9-5 18z",
	"",
];
const pick = (values: readonly string[], seed: number, step: number): string =>
	values[Math.floor(seed / step) % values.length] ?? "";
const uri = (svg: string) => `data:image/svg+xml,${encodeURIComponent(svg)}`;

function machine(seed: number): string {
	const body = pick(SHIRTS, seed, 1);
	return uri(
		`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" fill="${pick(BACKGROUNDS, seed, 3)}"/><path d="M32 8v8" stroke="${body}" stroke-width="3"/><circle cx="32" cy="7" r="3" fill="${body}"/><rect x="14" y="16" width="36" height="30" rx="8" fill="${body}"/><circle cx="25" cy="30" r="4" fill="#fff"/><circle cx="39" cy="30" r="4" fill="#fff"/><rect x="24" y="38" width="16" height="3" rx="1.5" fill="#fff"/><rect x="20" y="50" width="24" height="14" rx="4" fill="${body}"/></svg>`,
	);
}

export function worldFace(seed: number, automated: boolean): string {
	if (automated) {
		return machine(seed);
	}
	const hair = pick(HAIR, seed, 5);
	const shape = pick(HAIR_SHAPES, seed, 7);
	return uri(
		`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" fill="${pick(BACKGROUNDS, seed, 1)}"/><path d="M10 64c1-13 10-19 22-19s21 6 22 19z" fill="${pick(SHIRTS, seed, 3)}"/><rect x="28" y="38" width="8" height="9" fill="${pick(FACES, seed, 2)}"/><ellipse cx="32" cy="28" rx="12" ry="14" fill="${pick(FACES, seed, 2)}"/><path d="${shape}" fill="${hair}"/><circle cx="27" cy="29" r="1.4" fill="#1f2937"/><circle cx="37" cy="29" r="1.4" fill="#1f2937"/><path d="M28 35q4 3 8 0" stroke="#1f2937" stroke-width="1.2" fill="none" stroke-linecap="round"/></svg>`,
	);
}
