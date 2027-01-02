import {
	ArchiveIcon,
	CheckCircleIcon,
	CircleIcon,
	DuplicateIcon,
	EyeIcon,
	IssueDraftIcon,
	PlayIcon,
	ProjectIcon,
	SkipIcon,
} from "@primer/octicons-react";
import { signal } from "./states";
import s from "@/integrations/github/foundations/Primer.module.css";

// Apart from `states.ts`: the bundler keeps each of these calls in every load that imports that module.
export const planning = {
	BACKLOG: signal("Backlog", CircleIcon, s.gray, "label"),
	TODO: signal("Todo", CircleIcon, s.green, "label"),
	STARTED: signal("In progress", PlayIcon, s.amber, "label"),
	REVIEW: signal("In review", EyeIcon, s.blue, "label"),
	DONE: signal("Done", CheckCircleIcon, s.purple, "label"),
	NOT_PLANNED: signal("Not planned", SkipIcon, s.gray, "label"),
	DUPLICATE: signal("Duplicate", DuplicateIcon, s.gray, "label"),
};
export const project = {
	DRAFT: signal("Draft", IssueDraftIcon, s.gray, "state", "Issue"),
	ARCHIVED: signal("Archived", ArchiveIcon, s.gray, "label"),
	ITEM: signal("Project item", ProjectIcon, s.gray),
};
