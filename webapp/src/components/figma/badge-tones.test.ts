import { expect, it } from "vitest";

import type { StatusDefs } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";

// oxlint-disable-next-line import/no-relative-parent-imports -- The plugin cannot bundle the webapp's registries.
import { badgeTones } from "../../../../figma-plugin/src/review-view";

function tones(definitions: StatusDefs<string>) {
	return new Map(Object.entries(definitions).map(([code, def]) => [code, def.badgeVariant]));
}

it("keeps Figma review badge codes and tones in sync with the webapp", () => {
	expect(badgeTones.outcome).toStrictEqual(tones(OUTCOME_DEFS));
	expect(badgeTones.severity).toStrictEqual(tones(SEVERITY_DEFS));
});
