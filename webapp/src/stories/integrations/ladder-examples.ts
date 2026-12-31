import type { Prefix } from "@/integrations/define-integration";
import { boardExample } from "@/integrations/figma/foundations/fixtures";
import type { RefFacts } from "@/integrations/items/ItemReference";
import photo from "@/integrations/slack/foundations/Brand/iza.svg?no-inline";
import type { Visible, PlaceReference } from "@/lib/item-reference";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";
import { exampleReference as ref } from "./test-data";

export interface Sample {
	prefix: Prefix | "SL" | "OL" | "FG";
	to: Visible & { place?: PlaceReference };
	facts: RefFacts;
}

const hub = { provider: "GITHUB" };
const lab = { provider: "GITLAB", host: "code.example.org" };
const slack = { provider: "SLACK" };
const outline = { provider: "OUTLINE", host: "notes.example.org" };

const repo = ref({ ...hub, kind: "scm.repository", id: "22", title: "atlas/web" });
const project = ref({ ...lab, kind: "scm.repository", id: "23", title: "atlas/web" });
const channel = ref({ ...slack, kind: "chat.channel", id: "24", nativeLabel: "#fieldwork" });
const collection = ref({
	...outline,
	kind: "docs.collection",
	id: "25",
	title: "Research / Field notes",
});

function actor(provider: string, title: string, name: string) {
	return {
		person: ref({ provider, id: "51", kind: "person", title }),
		role: { code: name.toUpperCase(), name },
	};
}

export const samples: Sample[] = [
	{
		prefix: "GH",
		to: ref({
			...hub,
			kind: "scm.pull_request",
			id: "18",
			nativeLabel: "#18",
			title: "Save the last stop",
			place: repo,
			state: { code: "MERGED", name: "Merged" },
			url: "https://git.example.org/atlas/web/pull/18",
		}),
		facts: {
			at: hoursBefore(3),
			people: [actor("GITHUB", "Ari Rowan", "Author")],
			checks: [
				ref({
					...hub,
					id: "12",
					kind: "scm.check",
					title: "Route tests",
					state: { code: "SUCCESS", name: "Passed" },
				}),
			],
			labels: [ref({ ...hub, id: "78", kind: "scm.label", title: "navigation" })],
			evidence: {
				kind: "diff",
				location: "src/route.ts",
				text: "@@ -17,3 +17,3 @@\n const stops = route.stops;\n-return stops[0];\n+return stops.at(-1);\n }",
			},
		},
	},
	{
		prefix: "GL",
		to: ref({
			...lab,
			kind: "scm.pull_request",
			id: "19",
			nativeLabel: "!18",
			title: "Keep the route after a reload",
			place: project,
			state: { code: "OPEN", name: "Open" },
			url: "https://code.example.org/atlas/web/-/merge_requests/18",
		}),
		facts: {
			at: hoursBefore(2),
			people: [
				{
					role: { code: "COMMENT_AUTHOR", name: "Comment author" },
					person: ref({
						...lab,
						id: "52",
						kind: "person",
						title: "Eli Moss",
						nativeLabel: "emoss",
					}),
				},
			],
			checks: [
				ref({
					...lab,
					id: "35",
					kind: "scm.pipeline",
					nativeLabel: "#24",
					title: "Pipeline",
					state: { code: "RUNNING", name: "Running" },
				}),
			],
			evidence: {
				kind: "comment",
				diff: {
					location: "src/route.ts",
					text: "@@ -16,2 +16,2 @@\n const route = readRoute();\n-return route.stops[0];\n+return route.stops.at(-1);",
					selection: { side: "NEW", startLine: 17, endLine: 17 },
				},
				text: "Can we keep the first stop when the route has just one point?",
			},
		},
	},
	{
		prefix: "SL",
		to: ref({
			...slack,
			id: "20",
			kind: "chat.message",
			title: "The river path is closed…",
			place: channel,
			state: { code: "EDITED", name: "Edited" },
			url: "https://chat.example.org/archives/C010/p1890",
		}),
		facts: {
			at: minutesBefore(48),
			people: [
				{
					role: { code: "AUTHOR", name: "Author" },
					person: ref({
						...slack,
						id: "55",
						kind: "person",
						title: "Nell Finch",
						avatarUrl: new URL(photo, document.baseURI).href,
					}),
				},
			],
			evidence: {
				kind: "message",
				replies: { count: 3, at: minutesBefore(16) },
				text: "The river path is closed until noon. Meet at the west gate instead.",
			},
		},
	},
	{
		prefix: "OL",
		to: ref({
			...outline,
			id: "21",
			kind: "docs.document",
			title: "Crossing the river",
			place: collection,
			state: { code: "PUBLISHED", name: "Published" },
			url: "https://notes.example.org/doc/crossing",
		}),
		facts: {
			at: minutesBefore(34),
			people: [actor("OUTLINE", "Mika Reed", "Editor")],
			evidence: {
				kind: "passage",
				quote: "At high tide, take the steps beside the bridge.",
				location: "Route notes / West bank",
				text: "Follow the path to the old ferry. At high tide, take the steps beside the bridge.",
			},
		},
	},
	{
		prefix: "FG",
		to: { ...boardExample.to, url: "https://boards.example.org/board/walk" },
		facts: { ...boardExample.facts, at: minutesBefore(5) },
	},
];
