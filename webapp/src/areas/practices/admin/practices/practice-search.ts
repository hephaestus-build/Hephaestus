import { z } from "zod";
import {
	PRACTICE_SETUP_LEVEL_KINDS,
	type PracticeSetupLevelKind,
} from "@/components/practice-vocabulary/practice-setup-address";

import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { ITEM_KIND_VALUES } from "@/lib/item-kinds";

export const PRACTICE_SEARCH_PARAMS: ("focus" | "library")[] = ["focus", "library"];

export const practiceSearchSchema = z.object({
	focus: z.enum(ITEM_KIND_VALUES).optional().catch(undefined),
	library: z.boolean().optional().catch(undefined),
});

/**
 * What each level is called: the last crumb of its own path, and its title and the crumb it leaves
 * behind until its record has loaded.
 */
export const PRACTICE_SETUP_LEVEL_LABELS = {
	"catalog-group": "Catalog group",
	"catalog-practice": "Catalog practice",
	practice: "Practice",
	"practice-edit": "Edit practice",
	"practice-new": "Create practice",
} as const satisfies Record<PracticeSetupLevelKind, string>;

/** Levels holding a draft, so their close must reach the URL before anything animates out. */
export const GUARDED_LEVEL_KINDS = ["practice-edit", "practice-new"] as const;

export const practiceSetupSearchSchema = practiceSearchSchema.extend(
	detailStackSchema(PRACTICE_SETUP_LEVEL_KINDS).shape,
);
