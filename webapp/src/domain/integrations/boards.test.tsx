import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { board as figma } from "@/integrations/figma/foundations/board";
import { board as github } from "@/integrations/github/foundations/board";
import { board as gitlab } from "@/integrations/gitlab/foundations/Lifecycle/board";
import { board as outline } from "@/integrations/outline/foundations/board";
import { board as slack } from "@/integrations/slack/foundations/Lifecycle/board";
import type { Board } from "./contract/define-integration";

const boards: Board[] = [figma, github, gitlab, outline, slack];

describe.each(boards)("$prefix examples", ({ pieces, flows }) => {
	it("gives each example a unique address and resolves both ends of each transition", () => {
		const ids = new Set(pieces.map(({ id }) => id));
		expect(ids.size).toBe(pieces.length);
		for (const { transitions } of flows) {
			for (const { from, to } of transitions) {
				expect(ids.has(from), from).toBe(true);
				expect(ids.has(to), to).toBe(true);
			}
		}
	});
	it.each(["native", "compact"] as const)(
		"renders each %s example with a source and no missing values",
		(register) => {
			for (const piece of pieces) {
				expect(new URL(piece.source).protocol, piece.id).toBe("https:");
				const markup = renderToStaticMarkup(piece.render(register));
				expect(markup, piece.id).not.toBe("");
				expect(markup, piece.id).not.toMatch(/\[object Object\]|>\s*(?:NaN|undefined|null)\s*</u);
			}
		},
	);
});
