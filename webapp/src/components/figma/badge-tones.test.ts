import { expect, it } from "vitest";

import type { StatusDef } from "@/components/patterns/status/status-def";
import { INTERPRETATION_LOOK } from "@/domain/reviews/check-answer";
import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import { SEVERITY_DEFS } from "@/domain/reviews/severity-defs";

// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin cannot bundle the webapp's registries.
import { badgeTones } from "../../../../figma-plugin/src/review-view";

function tones(definitions: Record<string, Pick<StatusDef, "badgeVariant">>) {
	return new Map(Object.entries(definitions).map(([code, def]) => [code, def.badgeVariant]));
}

it("keeps Figma review badge codes and tones in sync with the webapp", () => {
	expect(badgeTones.outcome).toStrictEqual(tones({ ...OUTCOME_DEFS, ...INTERPRETATION_LOOK }));
	expect(badgeTones.severity).toStrictEqual(tones(SEVERITY_DEFS));
});
