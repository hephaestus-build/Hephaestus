import { STORY_NOW, minutesBefore } from "@/stories/story-clock";
import * as d from "./day";

export const examples = {
	Surface: { register: "native", children: d.after },
	Preview: { to: d.reference, facts: d.evidence },
	Evidence: { to: d.reference, facts: d.evidence },
	Mark: { "aria-label": "Outline" },
	Badge: { children: "Draft" },
	Highlight: { children: "21:40" },
	Timestamp: { at: minutesBefore(18), now: STORY_NOW },
	ReadingTime: { minutes: 3 },
	Counter: { label: "Drafts", count: 2 },
	TeamLogo: { name: "Harbor guide", emoji: "⚓" },
	CollectionIcon: { icon: "beaker", name: d.field.name, color: d.field.color },
	Avatar: { person: d.mira },
	Row: { item: { ...d.row, nested: 2, tasks: { completed: 2, total: 3 } } },
	CollectionTree: { collections: d.trees },
} as const;
