import { z } from "zod";
import { REVIEW_FILTER_MAX_LENGTH } from "@/areas/reviews/runs/review-format";
import { statusValues } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import { multiValue, narrowToEnum } from "@/lib/search-params";
import { REVIEW_TIMEFRAMES } from "./practice-profile-search";

export const checkFilters = {
	check: z.uuid().optional().catch(undefined),
	checkQuery: z.string().min(1).max(REVIEW_FILTER_MAX_LENGTH).optional().catch(undefined),
	checkOutcome: multiValue.transform((values) => narrowToEnum(values, statusValues(OUTCOME_DEFS))),
	checkSince: z.enum(REVIEW_TIMEFRAMES).optional().catch(undefined),
};
