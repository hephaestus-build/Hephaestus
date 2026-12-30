import { renderHook, waitFor } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import {
	gitlabMergeRequest,
	reviewItem,
	slackConversation,
} from "@/areas/reviews/practice-trace/fixtures";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { byProvider } from "@/integrations/registry";
import type { ProviderReference } from "@/lib/item-reference";

import { EvidenceOrigin, useEvidenceGlyph } from "./evidence-origin";

function glyph(reference: ProviderReference, sourceKind: string) {
	return renderHook(() => useEvidenceGlyph(evidenceSourceDef(sourceKind)), {
		wrapper: ({ children }) => <EvidenceOrigin value={reference}>{children}</EvidenceOrigin>,
	}).result;
}

describe("Evidence on reviewed work", () => {
	it.each([reviewItem, gitlabMergeRequest])(
		"identifies a diff from $reference.origin.provider by its native file glyph",
		async ({ reference }) => {
			const artwork = await byProvider.get(reference.origin.provider)?.artwork?.();
			const expected = artwork?.kind?.("scm.file");
			expect(expected).toBeDefined();
			const result = glyph(reference, "scm.pull-request.diff");
			await waitFor(() => expect(result.current).toBe(expected));
		},
	);

	it("keeps other sources, unavailable work and unrelated domains neutral", () => {
		const linked = "scm.linked-work-items";
		const diff = "scm.pull-request.diff";
		expect(glyph(reviewItem.reference, linked).current).toBe(evidenceSourceDef(linked).icon);
		expect(glyph({ availability: "UNAVAILABLE" }, diff).current).toBe(evidenceSourceDef(diff).icon);
		expect(glyph(slackConversation.reference, diff).current).toBe(evidenceSourceDef(diff).icon);
	});
});
