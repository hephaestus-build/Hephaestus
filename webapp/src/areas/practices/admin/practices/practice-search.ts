import { z } from "zod";
import {
	PRACTICE_SETUP_LEVEL_KINDS,
	type PracticeSetupLevelKind,
} from "@/components/practice-vocabulary/practice-setup-address";

import { detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";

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

export const practiceSetupSearchSchema = detailStackSchema(PRACTICE_SETUP_LEVEL_KINDS).extend({
	write: z.boolean().optional().catch(undefined),
});
