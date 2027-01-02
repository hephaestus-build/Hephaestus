/**
 * A practice that Hephaestus ships, read from the server's own files, so the stories show what a
 * member sees. Beside it, a picture that brings its own colors.
 */
import file from "@learning-resources/scope-one-reviewable-change/practice.md?raw";
import splitOrder from "@learning-resources/scope-one-reviewable-change/split-order.svg?raw";
import visual from "@learning-resources/scope-one-reviewable-change/visual.svg?raw";

const page = file.replace(/^---\n.*?\n---\n+/su, "");
const alt = /!\[(?<alt>[^\]]+)\]\(visual\.svg\)/u.exec(page)?.groups?.alt;
if (alt === undefined) {
	throw new Error("The shipped practice does not show visual.svg");
}

/** The page of "Keep the change reviewable" and its two pictures. */
export const shippedPractice = { page, visual: { svg: visual, alt }, splitOrder };

/**
 * A picture an admin drew with its own colors and no `pv-*` class: dark ink that the dark theme
 * would swallow without the light ground under it.
 */
export const unthemedVisual = {
	svg: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 200">
  <rect x="24" y="40" width="176" height="120" rx="12" fill="#f1f5f9" stroke="#334155" stroke-width="2"/>
  <text x="40" y="108" font-size="20" font-weight="600" fill="#0f172a">Before</text>
  <path d="M212 100h200" stroke="#334155" stroke-width="3" fill="none"/>
  <path d="M424 100l-14-9v18z" fill="#334155"/>
  <rect x="440" y="40" width="176" height="120" rx="12" fill="#dcfce7" stroke="#166534" stroke-width="2"/>
  <text x="456" y="108" font-size="20" font-weight="600" fill="#14532d">After</text>
</svg>`,
	alt: "A box labelled Before with an arrow to a green box labelled After.",
};
