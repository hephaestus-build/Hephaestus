import { z } from "zod";

import { PROBLEM_BASELINE_STATES } from "@/areas/reviews/vocabulary/scan-baseline-defs";
import {
	type ScanEntryStatus,
	SCAN_ENTRY_STATUSES,
} from "@/areas/reviews/vocabulary/scan-entry-defs";

export const REPORT_TABS = ["problems", "files", "practices"] as const;
export type ReportTab = (typeof REPORT_TABS)[number];

export const REPORT_FILE_FILTERS = [
	"JUDGED",
	"REUSED",
	"WITHHELD",
	"NOT_REVIEWED",
	"LISTED",
] as const satisfies readonly ScanEntryStatus[];

export const reportSearchSchema = z.object({
	tab: z.enum(REPORT_TABS).optional().catch(undefined),
	baseline: z.enum(PROBLEM_BASELINE_STATES).optional().catch(undefined),
	fileStatus: z.enum(SCAN_ENTRY_STATUSES).optional().catch(undefined),
});
