import { render, waitFor } from "@testing-library/react";
import type { ComponentType } from "react";
import { describe, expect, it } from "vitest";

import { evidenceSourceDef } from "@/domain/evidence/evidence-source-defs";
import { loadArtwork } from "@/domain/integrations/artwork";
import type { ProviderReference } from "@/domain/items/item-reference";
import { gitlabMergeRequest, reviewItem, slackConversation } from "@/mocks/fixtures/review-items";

import { CheckEvidence } from "./CheckEvidence";
import { EvidenceOrigin } from "./evidence-origin";

const drawing = (container: HTMLElement) => container.querySelector("svg")?.innerHTML;

const drawn = (Icon: ComponentType | undefined) =>
	Icon && drawing(render(<Icon />, { container: document.createElement("div") }).container);

/** The first drawing of the evidence is the glyph of its source. */
function evidence(reference: ProviderReference, sourceKind: string) {
	return render(
		<EvidenceOrigin value={reference}>
			<CheckEvidence
				citations={[
					{
						sourceKind,
						commit: null,
						endLine: null,
						hidden: null,
						path: null,
						piece: null,
						quote: "A quoted line",
						side: null,
						sourcePath: null,
						startLine: null,
						verification: null,
					},
				]}
			/>
		</EvidenceOrigin>,
	).container;
}

describe("Evidence on reviewed work", () => {
	it.each([reviewItem, gitlabMergeRequest])(
		"identifies a diff from $reference.origin.provider by its native file glyph",
		async ({ reference }) => {
			const artwork = await loadArtwork(reference.origin.provider);
			const expected = drawn(artwork?.kind?.("scm.file"));
			expect(expected).toBeDefined();
			const shown = evidence(reference, "scm.pull-request.diff");
			await waitFor(() => expect(drawing(shown)).toBe(expected));
		},
	);

	it.each([reviewItem, gitlabMergeRequest])(
		"uses the native change glyph for $reference.origin.provider",
		async ({ reference }) => {
			const artwork = await loadArtwork(reference.origin.provider);
			const expected = drawn(artwork?.kind?.(reference.kind));
			expect(expected).toBeDefined();
			const shown = evidence(reference, "scm.pull-request.core");
			await waitFor(() => expect(drawing(shown)).toBe(expected));
		},
	);

	it.each([
		["another source", reviewItem.reference, "scm.linked-work-items"],
		["unavailable work", { availability: "UNAVAILABLE" } as const, "scm.pull-request.diff"],
		["work of an unrelated domain", slackConversation.reference, "scm.pull-request.diff"],
	])("keeps %s neutral", (_, reference, sourceKind) => {
		const neutral = drawn(evidenceSourceDef(sourceKind).icon);
		expect(neutral).toBeDefined();
		expect(drawing(evidence(reference, sourceKind))).toBe(neutral);
	});
});
