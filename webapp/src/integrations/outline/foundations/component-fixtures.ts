import { STORY_NOW, minutesBefore } from "@/stories/story-clock";
import * as d from "./fixtures";

export const examples = {
	Surface: { register: "native", children: d.after },
	Preview: { to: d.reference, facts: d.evidence },
	Evidence: { to: d.reference, facts: d.evidence },
	Mark: { "aria-label": "Outline" },
	Badge: { children: "Draft" },
	Highlight: { children: "21:40" },
	Timestamp: { at: minutesBefore(18), now: STORY_NOW },
	CollectionIcon: { icon: "beaker", name: d.field.name, color: d.field.color },
	Avatar: { person: d.mira },
} as const;
