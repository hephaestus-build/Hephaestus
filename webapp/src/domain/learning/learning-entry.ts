import {
	BookOpenIcon,
	BriefcaseBusinessIcon,
	DumbbellIcon,
	FileTextIcon,
	GraduationCapIcon,
	type LucideIcon,
	SignpostIcon,
} from "lucide-react";

import { PracticeIcon } from "@/components/icons/concept-icons";
import { capitalise } from "@/lib/text";

/** An outcome, an activity or a resource of Learning, as another one names it. */
export interface EntryRef {
	key: string;
	/** `OUTCOME`, `ACTIVITY`, `RESOURCE`, or a kind that a newer server added. */
	kind: string;
	/** What an outcome or a resource is, such as `COMPETENCY` or `GUIDE`. An activity has none. */
	type: string | null;
	name: string;
}

type Sort = Pick<EntryRef, "kind" | "type">;

const SORTS: Record<string, { label: string; Icon: LucideIcon }> = {
	COMPETENCY: { label: "Competency", Icon: GraduationCapIcon },
	LEARNING_OUTCOME: { label: "Learning outcome", Icon: SignpostIcon },
	ACTIVITY: { label: "Activity", Icon: DumbbellIcon },
	PRACTICE: { label: "Practice", Icon: PracticeIcon },
	GUIDE: { label: "Guide", Icon: BookOpenIcon },
	EXAMPLE: { label: "Example", Icon: FileTextIcon },
	CASE: { label: "Case", Icon: BriefcaseBusinessIcon },
};

/** What a screen calls an entry. A type that this build does not know shows by its own name. */
export function entryLabel({ kind, type }: Sort): string {
	const name = type ?? kind;
	return SORTS[name]?.label ?? capitalise(name.toLowerCase().replaceAll("_", " "));
}

/** A competency with a color of its own takes its icon from `getGroupVisual`. */
export function entryIcon({ kind, type }: Sort): LucideIcon {
	return SORTS[type ?? kind]?.Icon ?? BookOpenIcon;
}
