// driver-kinds.ts — the runner of each run kind that a sandbox drives, by the server's AgentRunKind name. A kind joins
// here together with its server side (`SandboxRunKind`), so the gateway never offers a kind that no runner takes.

import { draftReport } from "./draft-report.ts";
import type { KindRunner } from "./driver.ts";
import { measureReview } from "./review-measure.ts";
import { turnRunner } from "./turn.ts";

const conversation = turnRunner();

export const KINDS: Readonly<Record<string, KindRunner>> = {
	REVIEW: measureReview,
	TURN: conversation,
	DIGEST: conversation,
	DRAFT_REPORT: draftReport,
};
