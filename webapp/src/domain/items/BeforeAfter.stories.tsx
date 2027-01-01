import preview from "#.storybook/preview";

import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { workNames } from "@/domain/items/item-kinds";
import { getInitials } from "@/domain/people/avatar";
import { capitalise } from "@/lib/text";
import { exampleReference as ref } from "@/stories/integrations/test-data";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { inStoryYear } from "@/stories/story-clock";
import { ItemReference, ItemScope } from "./ItemReference";
import { mention, sentence, writeSentence } from "./phrasing";
import { Sentence } from "./sentence";

const gitlab = { provider: "GITLAB", host: "code.example.org" };
const github = { provider: "GITHUB" };
const outline = { provider: "OUTLINE", host: "docs.example.org" };
const slack = { provider: "SLACK" };
const project = ref({ ...gitlab, id: "12", kind: "github.repository", title: "atlas/web" });
const repository = ref({ ...github, id: "14", kind: "github.repository", title: "atlas/web" });
const pull = ref({
	...github,
	id: "42",
	kind: "github.pull_request",
	place: repository,
	nativeLabel: "#18",
	title: "Save the route",
});
const otherPull = ref({
	...github,
	id: "43",
	kind: pull.kind,
	place: ref({ ...github, id: "15", kind: repository.kind, title: "delta/web" }),
	nativeLabel: "#18",
	title: "Save the route",
});
const merge = ref({
	...gitlab,
	id: "44",
	kind: "github.pull_request",
	place: project,
	nativeLabel: "!18",
	title: "Save the route",
});
const draft = {
	...merge,
	state: { code: "OPEN", name: "Open" },
	traits: [{ code: "DRAFT", name: "Draft" }],
};
const checks = ref({
	...gitlab,
	id: "76",
	kind: "scm.check",
	title: "Checks",
	state: { code: "PENDING", name: "Pending" },
});
const connection = ref({ ...gitlab, id: "24", kind: "connection", title: "GitLab" });
const account = ref({
	...gitlab,
	id: "25",
	kind: "account",
	title: "Sam",
	nativeLabel: "@sam-west",
});
const channel = ref({ ...slack, id: "27", kind: "chat.channel", nativeLabel: "C012ABC34" });
const routes = ref({ ...slack, id: "28", kind: "chat.channel", nativeLabel: "#routes" });
const message = ref({ ...slack, id: "29", kind: "chat.message", place: routes });
const author = ref({ ...slack, id: "30", kind: "person", title: "Sam" });
const collection = ref({ ...outline, id: "33", kind: "docs.collection", title: "Methods" });
const documentRef = ref({
	...outline,
	id: "34",
	kind: "outline.document",
	title: "Methods",
	place: ref({ ...outline, id: "35", kind: "docs.collection", title: "Research / Field notes" }),
});
const merged = { ...merge, state: { code: "MERGED", name: "Merged" } };
const work = workNames([pull, merge].map(({ kind, noun }) => ({ key: kind, name: noun })));

const pairs = [
	{
		id: "BA-01",
		label: "Practice card · Link in feedback",
		before: "See !18 ↗",
		after: <Sentence parts={sentence("See #18")} />,
		reason:
			"The author wrote #18. Only !18 has a known destination. Keep the original text until the target is certain.",
	},
	{
		id: "BA-02",
		label: "Integrations · Stop monitoring",
		before: "Stop monitoring atlas/web?",
		after: (
			<Sentence
				interactive={false}
				parts={sentence("Stop monitoring", mention(project, "named"), "on", gitlab.host, "?")}
			/>
		),
		reason:
			"Two servers can host the same path. Name the server whose project Hephaestus will stop monitoring.",
	},
	{
		id: "BA-03",
		label: "Integrations · Remove a Slack channel",
		before: "Remove #C012ABC34 and erase its data?",
		after: (
			<Sentence
				interactive={false}
				parts={sentence(
					"Remove",
					channel.origin.name,
					channel.noun.one,
					mention(channel, "named"),
					"and erase its data?",
				)}
			/>
		),
		reason: "Slack supplied a channel ID. Adding # makes it look like a channel name.",
	},
	{
		id: "BA-04",
		label: "Integrations · Remove an Outline collection",
		before: "Remove “Methods” and erase its mirror?",
		after: (
			<Sentence
				interactive={false}
				parts={sentence(
					"Remove",
					mention(collection, "named"),
					"(",
					outline.host,
					") and erase its mirror?",
				)}
			/>
		),
		reason:
			"Show the source of the collection before the administrator confirms which copy to erase.",
	},
	{
		id: "BA-05",
		label: "Instance administration · Last sync",
		before: "GitLab · Last sync 5 minutes ago",
		after: (
			<div className="grid gap-1">
				<ItemReference to={connection} level="rich" interactive={false} />
				<span>Last sync 5 minutes ago</span>
			</div>
		),
		reason:
			"Match the sync time and the Manage action to the same connection. Several connections can use GitLab.",
	},
	{
		id: "BA-06",
		label: "Review · Author account",
		before: <code>providerLogin = sam-north</code>,
		after: <ItemReference to={account} level="placed" interactive={false} />,
		reason:
			"Sam has two accounts. Only the identity attached to this work identifies the author here.",
	},
	{
		id: "BA-07",
		label: "Navigation · Workspace image",
		before: <code>{"<img src=github.com/{login}.png>"}</code>,
		after: (
			<span className="flex items-center gap-2">
				<Avatar size="sm" shape="square">
					<AvatarFallback>
						<span aria-hidden>{getInitials("Atlas")}</span>
					</AvatarFallback>
				</Avatar>
				Atlas
			</span>
		),
		reason:
			"An account on another server can have the same login. Use initials until a verified image is available.",
	},
	{
		id: "BA-08",
		label: "Work · Project filter",
		before: "Repository · atlas/web",
		after: (
			<Sentence
				interactive={false}
				parts={sentence(capitalise(project.noun.one), "·", mention(project, "placed"))}
			/>
		),
		reason:
			"GitLab calls this a project. Use the source and filter key to keep equal paths separate.",
	},
	{
		id: "BA-09",
		label: "Browser extension · Review confirmation",
		before: "atlas/web !18 · Save the route",
		after: <ItemReference to={merge} level="placed" interactive={false} />,
		reason:
			"The Hephaestus instance and the server that hosts the merge request can have different addresses.",
	},
	{
		id: "BA-10",
		label: "Review evidence · Slack message",
		before: "The conversation · “Use the west gate.”",
		after: (
			<ItemReference
				level="evidence"
				to={message}
				facts={{
					at: inStoryYear("03-18T09:14"),
					people: [{ person: author, role: { code: "MESSAGE_AUTHOR", name: "Author" } }],
					evidence: { kind: "message", text: "Use the west gate." },
				}}
			/>
		),
		reason:
			"The same sentence can appear twice in a thread. Tie the excerpt to the recorded message and its author.",
	},
	{
		id: "BA-11",
		label: "FigJam · Two sticky notes",
		before: "On the board · Exit · Exit · Show in file",
		after: (
			<div className="grid min-w-0 gap-3 @[58rem]/review:grid-cols-2">
				{[
					{ id: "71", section: "North" },
					{ id: "72", section: "South" },
				].map(({ id, section }) => (
					<ItemReference
						key={id}
						level="evidence"
						to={ref({ provider: "FIGMA", id, kind: "design.sticky", title: "Sticky note" })}
						facts={{
							evidence: {
								kind: "board",
								text: "Exit",
								board: { section, notes: [{ text: "Exit", paper: "white", shape: "rectangle" }] },
							},
						}}
					/>
				))}
			</div>
		),
		reason:
			"Each note has its own section and element ID. Check that the selected note still exists before opening it.",
	},
	{
		id: "BA-12",
		label: "Work · Merge request",
		before: "Save the route · web !18",
		after: (
			<ItemReference level="rich" to={draft} facts={{ checks: [checks] }} interactive={false} />
		),
		reason: "The merge request is open and still a draft. Pending checks have no result yet.",
	},
	{
		id: "BA-13",
		label: "Work log · Text export",
		before: "Save the route · atlas/web18 · merged",
		after: writeSentence(sentence(mention(merged, "placed"), "·", merged.state.name)),
		reason:
			"The export travels without its page. Include the recorded label and host when the source confirms them.",
	},
	{
		id: "BA-14",
		label: "Overview · Longest wait",
		before: "Longest wait · #18",
		after: (
			<ItemScope items={[pull, otherPull]}>
				<Sentence interactive={false} parts={sentence("Longest wait ·", mention(pull, "named"))} />
			</ItemScope>
		),
		reason:
			"Two queues contain a pull request with the same number and title. Include the repository in the summary.",
	},
	{
		id: "BA-15",
		label: "Practice card · Copy on the work",
		before: "On #18",
		after: (
			<ItemScope items={[pull, otherPull]}>
				<Sentence interactive={false} parts={sentence("On", mention(pull, "short"))} />
			</ItemScope>
		),
		reason: "Both repositories are called web. Keep the owner in the short reference to the copy.",
	},
	{
		id: "BA-16",
		label: "Home · Recent document",
		before: "Document Methods",
		after: <ItemReference to={documentRef} level="placed" interactive={false} />,
		reason:
			"Methods appears in several collections. Show the authorized parent path beside the title.",
	},
	{
		id: "BA-17",
		label: "History · Missing source",
		before: "Pull request !18",
		after: <Sentence parts={sentence("Work", "!18")} />,
		reason:
			"This historical record has a label but no confirmed source. Today’s only connection cannot identify the original tool.",
	},
	{
		id: "BA-18",
		label: "Hephaestus · Sources for an answer",
		before: "Your recent pull requests and issues",
		after: <Sentence parts={sentence("Your recent", work.many, "and issues")} />,
		reason:
			"Only the category can be disclosed. It includes both pull requests and merge requests.",
	},
	{
		id: "BA-19",
		label: "Activity · Mixed column",
		before: "PRs or MRs",
		after: <Sentence parts={sentence(capitalise(work.many))} />,
		reason: "Count both kinds together. Keep the same unit in the table, chart and tooltip.",
	},
	{
		id: "BA-20",
		label: "Server · Progress message",
		before: "Reading your pull requests and issues…",
		after: writeSentence(sentence("Reading your", work.many, "and issues…")),
		reason:
			"The server writes this line. Use the same category in each language and count issues separately.",
	},
];

const meta = preview.meta({ parameters: { layout: "fullscreen" } });

function BeforeAfter() {
	return (
		<main className="mx-auto grid max-w-6xl gap-8 px-4 py-6 sm:px-8 sm:py-9">
			<header className="grid gap-3">
				<h1 className="text-2xl type-display sm:text-3xl">Before and after</h1>
				<p className="max-w-prose text-sm text-muted-foreground">
					Twenty places where the source matters. Each pair uses invented data. The proposed view
					shows what the reader can see once the required facts are available.
				</p>
			</header>
			{pairs.map(({ id, label, before, after, reason }) => (
				<section key={id} id={id} className="grid min-w-0 gap-1">
					<ReviewFrame id={id} label={label}>
						<dl className="grid w-full min-w-0 gap-2 text-sm wrap-anywhere">
							<dt className="text-xs text-muted-foreground">Before</dt>
							<dd>{before}</dd>
							<dt className="mt-1 border-t pt-3 text-xs text-muted-foreground">After</dt>
							<dd className="min-w-0">{after}</dd>
						</dl>
					</ReviewFrame>
					<p className="max-w-prose text-sm text-muted-foreground">{reason}</p>
				</section>
			))}
		</main>
	);
}

export const TwentyPlaces = meta.story({ render: () => <BeforeAfter /> });
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	render: () => <BeforeAfter />,
});
