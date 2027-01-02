import type { ReactNode } from "react";
import type {
	Availability,
	Board,
	Piece,
	Section,
} from "@/domain/integrations/contract/define-integration";
import { AvatarStack } from "@/integrations/outline/components/AvatarStack";
import { Code } from "@/integrations/outline/components/Code";
import { EditorHeading } from "@/integrations/outline/components/EditorHeading";
import { Highlight } from "@/integrations/outline/components/Highlight";
import { LiveSelection } from "@/integrations/outline/components/LiveSelection";
import { Surface } from "@/integrations/outline/components/Surface";
import {
	Backlinks,
	CollectionHeading,
	CollectionTree,
	DocumentMention,
	PageIcon,
	WorkspaceSidebar,
} from "@/integrations/outline/examples/CollectionTree";
import { DocumentLibrary } from "@/integrations/outline/examples/DocumentLibrary";
import { DocumentPath } from "@/integrations/outline/examples/DocumentPath";
import { MobileComments } from "@/integrations/outline/examples/MobileComments";
import { PinnedDocuments } from "@/integrations/outline/examples/PinnedDocuments";
import { adapter } from "@/integrations/outline/integration";
import {
	collectionIconNames,
	OutlineCollectionIcon,
} from "@/integrations/outline/items/document/CollectionIcon";
import { CommentedPage } from "@/integrations/outline/items/document/CommentedPage";
import {
	CommentDraft,
	Comments,
	CommentThread,
	Notification,
	Reactions,
	ThreadMenu,
} from "@/integrations/outline/items/document/CommentThread";
import { CompareVersions } from "@/integrations/outline/items/document/CompareVersions";
import { Contributors, Mention } from "@/integrations/outline/items/document/Contributors";
import { Contents, DocumentPage } from "@/integrations/outline/items/document/DocumentPage";
import { DocumentPreview } from "@/integrations/outline/items/document/DocumentPreview";
import {
	DocumentMeta,
	DocumentNotice,
	DocumentRow,
	DocumentStatus,
	TaskCount,
} from "@/integrations/outline/items/document/DocumentRow";
import {
	DataTable,
	FileAttachment,
	Notice,
	Template,
	TodoList,
	ToggleBlock,
} from "@/integrations/outline/items/document/EditorBlocks";
import {
	CommandMenu,
	DocumentCommands,
	FindDocument,
	Formatting,
	NoticeMenu,
	Offline,
	PageTools,
	RevisionCommands,
	TemplatePicker,
	Toast,
} from "@/integrations/outline/items/document/EditorChrome";
import {
	Passage,
	ReferencePage,
	NativePreview,
	NativeEvidence,
	DocumentExcerpt,
} from "@/integrations/outline/items/document/Preview";
import {
	ChangePosition,
	HistoryLine,
	RecordedEvent,
	RevisionDiff,
	RevisionHistory,
} from "@/integrations/outline/items/document/RevisionHistory";
import { Sharing } from "@/integrations/outline/items/document/Sharing";
import { Brand } from "./Brand";
import { examples } from "./component-fixtures";
import {
	after,
	comparison,
	notes,
	focusedReply,
	results,
	pins,
	recent,
	afterMove,
	answer,
	before,
	beforeMove,
	change,
	crossings,
	current,
	editors,
	evidence,
	ferry,
	field,
	finalThread,
	archived,
	removed,
	archiveEvent,
	audience,
	deleted,
	restored,
	retrieved,
	deletedVersion,
	unpublish,
	longTitle,
	mira,
	orin,
	path,
	permissions,
	publicLink,
	inherited,
	previous,
	quay,
	question,
	ramp,
	reference,
	reopened,
	reportDate,
	resolved,
	retired,
	revisions,
	routeTable,
	row,
	rue,
	sections,
	sol,
	tasks,
	team,
	template,
	templates,
	trees,
	update,
} from "./fixtures";
import {
	Archive,
	Collection,
	Comment,
	Document,
	Done,
	Drafts,
	History,
	Link,
	Move,
	Padlock,
	Pin,
	Publish,
	Restore,
	Starred,
	Trash,
} from "./glyphs";
import { parts } from "./parts";
import { samples } from "./samples";
import { app, component, scene, sources } from "./sources";
import { iconSize } from "./tokens";
import styles from "./Colors.module.css";

const available = (sourceField: string): Availability => ({
	status: "available",
	field: sourceField,
});
const needed = (sourceField: string): Availability => ({ status: "needed", field: sourceField });
const example = { status: "example" } satisfies Availability;
const documentTitle = available("ItemRef.title, ItemRef.container");
const stateFact = available("ItemFacts.facts · state");
const eventFact = available("ItemEvent.name, ItemEvent.occurredAt, ItemRef.title");
const historyFact = needed("Event.name, actor, createdAt");
const revisionFact = needed("Revision.createdAt, createdBy, collaborators");
const commentFact = needed("Comment.data, anchorText, parentCommentId, createdBy, createdAt");
const resolutionFact = needed("Comment.resolvedBy, resolvedAt, replies");
const pageFact = needed("Document.icon, parentDocumentId, updatedBy, updatedAt");
const templateFact = needed("Template.title, data, collectionId, publishedAt");
const notices = needed("Document.data · notice attributes and text");
const extra = needed("Document.data · selected blocks");
const wide = { wide: true };
function section(category: Section) {
	return (
		id: `OL-${number}`,
		label: string,
		source: string,
		availability: Availability,
		content: ReactNode,
		options?: Pick<Piece, "note" | "compare" | "wide">,
	): Piece => ({
		id,
		section: category,
		label,
		source,
		availability,
		...options,
		render: (register) => <Surface register={register}>{content}</Surface>,
	});
}
const brand = section("brand");
const kind = section("kinds");
const life = section("lifecycle");
const activity = section("activities");
const people = section("people");
const ref = section("references");
const block = section("evidence");
const view = section("compositions");

const noticeOptions = { ...wide, note: "The reason appears with the archive notice." };
const names = [
	"slate",
	"blue",
	"marine",
	"violet",
	"orange",
	"pink",
	"yellow",
	"mint",
	"green",
	"magenta",
	"black",
];
const glyphs = [
	Document,
	Drafts,
	Collection,
	Publish,
	Move,
	Comment,
	Done,
	History,
	Restore,
	Archive,
	Trash,
];
const pieces = [
	{
		id: "OL-01",
		section: "brand",
		label: "Outline",
		source: sources.brand,
		availability: example,
		note: "The site uses a lowercase name. The sidebar uses the app name.",
		render: (register) => <Brand register={register} />,
	},
	brand(
		"OL-02",
		"Outline icon",
		component("Icons/OutlineIcon"),
		example,
		<div className={styles.sizes}>
			{[
				iconSize.tiny,
				iconSize.disclosure,
				iconSize.action,
				iconSize.regular,
				iconSize.brand,
				iconSize.title,
			].map((size) => (
				<span key={size}>
					<adapter.mark size={size} aria-hidden />
					{size}
				</span>
			))}
		</div>,
	),
	brand(
		"OL-03",
		"Icon colors",
		`${app}shared/constants.ts`,
		example,
		<div className={styles.palette}>
			{names.map((color) => (
				<span key={color} data-color={color} role="img" aria-label={color} />
			))}
		</div>,
	),
	brand(
		"OL-04",
		"Outline Icons",
		sources.icons,
		example,
		<div className={styles.iconSet}>
			{glyphs.map((Icon, i) => (
				<Icon key={i} />
			))}
		</div>,
		{ note: "Outline draws its icons on a 24 px grid." },
	),
	brand(
		"OL-05",
		"Document title",
		sources.page,
		example,
		<h2 className={styles.pageTitle}>{ferry.title}</h2>,
		{ note: "Outline sets the title at 2.25 em with a line height of 1.25." },
	),
	brand(
		"OL-06",
		"Collection icons",
		`${app}shared/utils/IconLibrary.tsx`,
		available("OutlineCollection.icon, color"),
		<div className={styles.iconSet}>
			{["collection", ...collectionIconNames(), "letter", "📘"].map((icon) => (
				<OutlineCollectionIcon key={icon} icon={icon} color={field.color} name={field.name} />
			))}
		</div>,
	),

	kind(
		"OL-07",
		"Workspace",
		sources.kind,
		example,
		<WorkspaceSidebar
			workspace="Harbor guide"
			logo="⚓"
			collections={trees}
			drafts={2}
			starred={[crossings, ramp]}
		/>,
	),
	kind(
		"OL-08",
		"Collection",
		sources.book,
		available("OutlineCollection.name, icon, color, description, documentCount"),
		<CollectionHeading collection={field} />,
	),
	kind(
		"OL-09",
		"Document",
		sources.kind,
		documentTitle,
		<DocumentRow item={{ title: ferry.title, collection: field.name }} />,
	),
	kind(
		"OL-10",
		"Nested document",
		sources.kind,
		needed("Document.parentDocumentId, collectionId, title, icon"),
		<>
			<DocumentPath collection={field} path={path} />
			<DocumentMention page={ferry} />
		</>,
	),
	kind("OL-11", "Template", sources.template, templateFact, <Template {...template} />),
	kind("OL-12", "Revision", sources.history, revisionFact, <HistoryLine entry={previous} />),
	kind(
		"OL-13",
		"Comment",
		sources.comments,
		commentFact,
		<CommentThread
			thread={{
				root: { author: rue, text: "Can we add a photo of the ramp?", time: "6 mins ago" },
				replies: [],
			}}
		/>,
	),
	kind("OL-14", "Reply", sources.comments, commentFact, <CommentThread thread={answer} />),
	kind(
		"OL-15",
		"Reactions",
		sources.comments,
		needed("Comment.reactions"),
		<Reactions
			reactions={[
				{ emoji: "👍", people: [mira, sol], mine: true },
				{ emoji: "⛴️", people: [rue] },
			]}
		/>,
	),
	kind(
		"OL-16",
		"File attachment",
		sources.insert,
		needed("Document.data · attachment name and size"),
		<FileAttachment name="East Quay timetable.pdf" size="416 KB" />,
	),
	kind(
		"OL-17",
		"Private collection",
		sources.book,
		needed("Collection.permission"),
		<CollectionTree collections={trees.slice(1, 2)} />,
	),
	kind(
		"OL-18",
		"Drafts",
		component("Sidebar/components/DraftsLink"),
		needed("Document.title, publishedAt, updatedBy, updatedAt"),
		<DocumentRow
			item={{
				title: "Low tide",
				draft: true,
				empty: true,
				change: { actor: "You", action: "created", time: "2 hours ago" },
			}}
		/>,
	),
	kind(
		"OL-19",
		"Starred",
		component("Sidebar/components/Starred"),
		needed("Star.documentId, Document.icon"),
		<span className={styles.row}>
			<Starred className={styles.star} />
			Starred <DocumentMention page={ferry} />
		</span>,
	),
	kind(
		"OL-20",
		"Pinned",
		component("DocumentChip"),
		needed("Pin.documentId, Document.icon"),
		<span className={styles.row}>
			<Pin />
			<span className={styles.chip}>
				<PageIcon page={ramp} size={iconSize.action} />
				{ramp.title}
			</span>
		</span>,
	),

	life(
		"OL-21",
		"New draft",
		scene("Editor"),
		example,
		<DocumentPage page={{ title: "", path: [], draft: true }}>
			<p className={styles.muted}>Type ‘/’ to insert, or start writing…</p>
		</DocumentPage>,
	),
	life(
		"OL-22",
		"Draft",
		component("DocumentListItem"),
		needed("Document.publishedAt, createdBy, createdAt"),
		<DocumentRow
			item={{
				title: ferry.title,
				draft: true,
				change: { actor: mira.name, action: "created", time: "1 hour ago" },
			}}
		/>,
	),
	life(
		"OL-23",
		"Published",
		sources.metadata,
		needed("Document.publishedAt, updatedBy"),
		<>
			<DocumentStatus state="PUBLISHED" />
			<DocumentMeta change={{ actor: mira.name, action: "published", time: "1 hour ago" }} />
		</>,
	),
	life("OL-24", "Edited", sources.revisions, revisionFact, <HistoryLine entry={previous} />),
	life(
		"OL-25",
		"Archived",
		sources.notices,
		needed("Document.archivedAt, updatedBy, archive reason"),
		<DocumentNotice notice={archived} />,
		noticeOptions,
	),
	life(
		"OL-26",
		"Deleted",
		sources.notices,
		needed("Document.deletedAt, deletedBy"),
		<DocumentNotice notice={removed} />,
		{ ...wide, note: "Outline calculates the date from the day the document went to Trash." },
	),
	life(
		"OL-27",
		"Permanently delete",
		sources.actions,
		example,
		<span className={styles.row}>
			<Trash />
			Permanently delete
		</span>,
		{ note: "After permanent deletion there’s no document to restore." },
	),
	life("OL-28", "Active", sources.document, stateFact, <DocumentStatus state="ACTIVE" />, {
		note: "The current item facts distinguish active from archived. They don’t tell us whether a document is a draft.",
	}),
	life("OL-29", "Archived", sources.document, stateFact, <DocumentStatus state="ARCHIVED" />),
	life(
		"OL-30",
		"Most recent",
		scene("Comments/CommentSortMenu"),
		commentFact,
		<Comments threads={[question]} filter="Most recent" />,
		{ compare: "waiting", note: "Sol asks for a detail that the guide leaves out." },
	),
	life(
		"OL-31",
		"Order in doc",
		scene("Comments/CommentSortMenu"),
		commentFact,
		<Comments threads={[answer]} filter="Order in doc" />,
		{ compare: "comment" },
	),
	life(
		"OL-32",
		"Resolved",
		sources.comments,
		resolutionFact,
		<Comments threads={[resolved]} filter="Resolved" />,
		{ compare: "done" },
	),
	life(
		"OL-33",
		"Mark as unresolved",
		`${app}app/actions/definitions/comments.tsx`,
		needed("Comment.resolvedAt, replies"),
		<CommentThread thread={reopened} />,
	),
	life(
		"OL-34",
		"Draft template",
		`${app}app/scenes/Settings/components/TemplatesTable.tsx`,
		templateFact,
		<Template {...template} draft />,
	),
	life(
		"OL-35",
		"Template published",
		`${app}app/actions/definitions/templates.tsx`,
		templateFact,
		<Template {...template} />,
	),
	life(
		"OL-36",
		"New document",
		sources.template,
		needed("Document.templateId, data, createdBy"),
		<DocumentPage page={{ title: ferry.title, path, draft: true }}>
			<p>
				{reportDate} · {mira.name}
			</p>
			<p>
				<strong>Stop </strong>
				{quay.title}
			</p>
			<p>
				<strong>Last boarding </strong>
				<span className={styles.placeholder}>Time the gate closes</span>
			</p>
		</DocumentPage>,
	),
	life(
		"OL-37",
		"Publish to web",
		sources.sharing,
		needed("Share.published, Document.memberships"),
		<Sharing audience={audience} members={permissions} access={{ state: "private" }} />,
	),
	life(
		"OL-38",
		"Copy public link",
		sources.sharing,
		needed("Share.published, Document.memberships"),
		<Sharing audience={audience} members={permissions} access={publicLink} />,
		{ note: "A public link has its own setting. Publishing to a collection doesn’t turn it on." },
	),
	life(
		"OL-39",
		"Collections",
		sources.book,
		available("OutlineCollection.name, icon, color"),
		<CollectionTree collections={[field]} />,
	),
	life(
		"OL-40",
		"Archive collection",
		`${app}app/scenes/Collection/components/Notices.tsx`,
		needed("Collection.archivedBy, archivedAt"),
		<>
			<DocumentPath path={["Archive", field.name]} />
			<DocumentNotice notice={{ state: "ARCHIVED", actor: mira.name, time: "2 days ago" }} />
		</>,
	),
	life(
		"OL-41",
		"Previous version",
		sources.revisions,
		revisionFact,
		<HistoryLine entry={previous} />,
	),
	life(
		"OL-42",
		"Current version",
		sources.revisions,
		revisionFact,
		<HistoryLine entry={current} />,
	),
	life(
		"OL-43",
		"Revision deleted",
		sources.revisions,
		needed("Revision.deletedAt"),
		<HistoryLine entry={deletedVersion} />,
	),

	activity(
		"OL-44",
		"Published",
		sources.events,
		eventFact,
		<RecordedEvent page={ferry.title} event="published" time="1 hour ago" />,
	),
	activity(
		"OL-45",
		"Updated",
		sources.metadata,
		eventFact,
		<RecordedEvent page={ferry.title} event="updated" time="12 mins ago" />,
	),
	activity(
		"OL-46",
		"Archived",
		sources.events,
		eventFact,
		<RecordedEvent page={ferry.title} event="archived" time={archiveEvent.time} />,
	),
	activity(
		"OL-47",
		"Published",
		sources.events,
		historyFact,
		<HistoryLine entry={{ event: "documents.publish", actor: mira.name, time: "1 hour ago" }} />,
	),
	activity("OL-48", "Unpublished", sources.events, historyFact, <HistoryLine entry={unpublish} />),
	activity(
		"OL-49",
		"Moved",
		sources.events,
		historyFact,
		<HistoryLine entry={{ event: "documents.move", actor: rue.name, time: "26 mins ago" }} />,
	),
	activity("OL-50", "Archived", sources.events, historyFact, <HistoryLine entry={archiveEvent} />),
	activity("OL-51", "Restored", sources.events, historyFact, <HistoryLine entry={restored} />),
	activity("OL-52", "Deleted", sources.events, historyFact, <HistoryLine entry={deleted} />),
	activity(
		"OL-53",
		"Moved from trash",
		sources.events,
		historyFact,
		<HistoryLine entry={retrieved} />,
	),
	activity(
		"OL-54",
		"Added",
		sources.events,
		needed("Event.actor, user, createdAt"),
		<HistoryLine
			entry={{
				event: "documents.add_user",
				actor: mira.name,
				person: rue.name,
				time: "43 mins ago",
			}}
		/>,
	),
	activity(
		"OL-55",
		"Removed",
		sources.events,
		needed("Event.actor, user, createdAt"),
		<HistoryLine
			entry={{
				event: "documents.remove_user",
				actor: mira.name,
				person: orin.name,
				time: "30 mins ago",
			}}
		/>,
	),
	activity(
		"OL-56",
		"Edited via API",
		`${app}app/scenes/Document/components/History/utils.ts`,
		needed("Revision.sourceMetadata.authType, createdBy, createdAt"),
		<HistoryLine entry={{ ...previous, editors: [sol], via: "API" }} />,
		{ note: "Outline keeps the author’s name when an app makes the edit." },
	),
	activity(
		"OL-57",
		"Edited via MCP",
		`${app}app/scenes/Document/components/History/utils.ts`,
		needed("Revision.sourceMetadata.authType, createdBy, createdAt"),
		<HistoryLine entry={{ ...previous, editors: [mira], via: "MCP" }} />,
	),
	activity(
		"OL-58",
		"Left a comment on",
		sources.notification,
		needed("Notification.actor, document, comment, createdAt"),
		<Notification
			actor={sol}
			action="comment"
			title={ferry.title}
			collection={field.name}
			time="52 minutes ago"
			text={question.root.text}
		/>,
	),
	activity(
		"OL-59",
		"Resolved a comment on",
		sources.notification,
		needed("Notification.actor, document, createdAt"),
		<Notification
			actor={sol}
			action="resolved"
			title={ferry.title}
			collection={field.name}
			time="10 minutes ago"
		/>,
	),
	activity(
		"OL-60",
		"Mentioned your group in",
		sources.notification,
		needed("Notification.actor, document, createdAt"),
		<Notification
			actor={rue}
			action="group"
			title={ferry.title}
			collection={field.name}
			time="15 minutes ago"
		/>,
	),
	activity(
		"OL-61",
		"Link copied to clipboard",
		`${app}app/actions/definitions/comments.tsx`,
		example,
		<Toast text="Link copied to clipboard" />,
	),
	activity(
		"OL-62",
		"Thread resolved",
		`${app}app/actions/definitions/comments.tsx`,
		example,
		<Toast text="Thread resolved" />,
	),

	people(
		"OL-63",
		"Users",
		sources.role,
		needed("User.name, color, role"),
		<Contributors title="Users" members={team} />,
	),
	people(
		"OL-64",
		"Contributors",
		scene("Insights"),
		needed("Document.createdBy, updatedBy, collaboratorIds"),
		<Contributors
			title="Contributors"
			members={[
				{ person: mira, role: "Creator" },
				{ person: sol, role: "Last edited" },
				{ person: rue, role: "Previously edited" },
			]}
		/>,
		{ compare: "people" },
	),
	people(
		"OL-65",
		"Viewers",
		component("DocumentViews"),
		example,
		<Contributors
			title="Viewers"
			members={[
				{ person: mira, role: "Currently editing" },
				{ person: rue, role: "Currently viewing" },
				{ person: sol, role: "Viewed 5 mins ago" },
			]}
		/>,
	),
	people(
		"OL-66",
		"Viewed by",
		scene("DocumentMeta"),
		needed("Document.updatedBy, updatedAt, commentCount, viewers"),
		<DocumentMeta change={update} comments={1} viewers={6} />,
	),
	people(
		"OL-67",
		"Collaborators",
		component("Facepile"),
		needed("Revision.collaborators"),
		<span className={styles.row}>
			<AvatarStack people={editors} />
			{editors.map((p) => p.name).join(", ")}
		</span>,
	),
	people(
		"OL-68",
		"People and groups",
		component("Sharing/Document/SharePopover"),
		needed("Document memberships and permissions"),
		<Sharing
			audience={{ permission: "Can edit" }}
			members={permissions}
			access={{ state: "private" }}
		/>,
	),
	people(
		"OL-69",
		"Mention",
		`${app}shared/editor/components/Mentions.tsx`,
		needed("Document.data · user mention"),
		<p>
			Ask <Mention target={rue} /> for the new sign.
		</p>,
	),
	people(
		"OL-70",
		"Group mention",
		`${app}shared/editor/components/Mentions.tsx`,
		needed("Document.data · group mention"),
		<p>
			<Mention target={{ group: "Night crew" }} /> checked both gates.
		</p>,
	),
	people(
		"OL-71",
		"Unknown",
		sources.role,
		needed("Comment.createdBy, createdAt, data"),
		<CommentThread
			thread={{
				root: { author: null, time: "1 week ago", text: "The gate used to be under the clock." },
				replies: [],
			}}
		/>,
		{ note: "Outline attributes a deleted account’s comments to Unknown." },
	),
	people(
		"OL-72",
		"Currently editing",
		`${app}app/editor/extensions/Multiplayer.ts`,
		example,
		<>
			<AvatarStack people={editors} />
			<p className={styles.live}>
				<LiveSelection person={mira} text="Last boarding" /> at East Quay
			</p>
			<p className={styles.live}>
				<LiveSelection person={sol} text="21:40" /> every evening
			</p>
			<p className={styles.live}>
				<LiveSelection person={rue} text="Sunday" /> included
			</p>
		</>,
		wide,
	),
	people(
		"OL-73",
		"Collaborators",
		sources.revisions,
		revisionFact,
		<HistoryLine entry={{ ...previous, editors }} />,
		{ note: "A revision with more than two editors shows the number of people." },
	),

	ref(
		"OL-74",
		"Collections",
		component("Sidebar/components/DocumentTree"),
		needed("Collection.documents, Document.parentDocumentId, publishedAt"),
		<CollectionTree collections={trees} />,
		{ note: "A document can contain documents. A dashed outline identifies a draft." },
	),
	ref(
		"OL-75",
		"Breadcrumb",
		component("DocumentBreadcrumb"),
		needed("Document.parentDocumentId, ancestor titles"),
		<DocumentPath collection={field} path={[...path, ferry.title]} />,
	),
	ref(
		"OL-76",
		"Contents",
		scene("Contents"),
		needed("Document.data · headings"),
		<Contents sections={sections} />,
	),
	ref(
		"OL-77",
		"Backlinks",
		scene("References"),
		needed("Backlinks and their document titles"),
		<Backlinks
			documents={[
				ramp,
				{ title: "On call after dark", emoji: "🔦" },
				{ title: "Ticket office hours" },
			]}
		/>,
	),
	ref(
		"OL-78",
		"Document mention",
		`${app}shared/editor/components/Mentions.tsx`,
		needed("Document.data · document mention and icon"),
		<p>
			For wheels or luggage, see <DocumentMention page={ramp} />.
		</p>,
	),
	ref(
		"OL-79",
		"Search",
		component("CommandBar/CommandBar"),
		example,
		<FindDocument query="last ferry" results={results} />,
		{ note: "The two documents have the same title. Their paths distinguish them." },
	),
	ref(
		"OL-80",
		"Search documents",
		component("CommandBar/CommandBar"),
		example,
		<FindDocument query="overnight ferry" results={[]} />,
	),
	ref(
		"OL-81",
		"Copy link",
		sources.routes,
		needed("Document.url, server host"),
		<span className={styles.row}>
			<Link />
			<bdi dir="ltr">notes.example.org/doc/the-last-ferry-qY3bQx8Mtz</bdi>
		</span>,
		{ note: "The host identifies this self-hosted workspace." },
	),
	ref(
		"OL-82",
		"Copy link to comment",
		sources.routes,
		needed("Document.url, Comment.id, resolvedAt"),
		<span className={styles.row}>
			<Comment />
			<bdi dir="ltr">
				/doc/the-last-ferry-qY3bQx8Mtz?commentId=5828029e-1407-4e8d-a3c1-43c5994ba834&amp;resolved=1
			</bdi>
		</span>,
	),
	ref(
		"OL-83",
		"Deleted collection",
		component("DocumentBreadcrumb"),
		needed("Document.isCollectionDeleted"),
		<DocumentPath path={["Trash", "Deleted collection"]} />,
	),
	ref(
		"OL-84",
		"No access",
		sources.sharing,
		example,
		<span className={styles.row}>
			<Padlock />
			Document unavailable
		</span>,
		{ note: "A reader without access sees neither the title nor the collection." },
	),
	ref("OL-85", "Unknown status", sources.document, example, <DocumentStatus state="UNKNOWN" />, {
		note: "An unrecognized state has no implied publication status.",
	}),
	ref(
		"OL-86",
		"Document title",
		sources.page,
		documentTitle,
		<DocumentRow item={{ title: longTitle, collection: field.name }} />,
		wide,
	),
	ref(
		"OL-87",
		"Document title",
		sources.page,
		documentTitle,
		<div dir="rtl" className={styles.stack}>
			<DocumentRow
				item={{ title: "العبّارة الأخيرة إلى الرصيف الشرقي", collection: "دليل الميناء" }}
			/>
		</div>,
	),
	ref(
		"OL-88",
		"Removed",
		sources.actions,
		example,
		<span className={styles.row}>
			<Archive />
			Removed
		</span>,
		{ note: "A removed reference doesn’t tell us whether the document is still in Trash." },
	),

	block(
		"OL-89",
		"Text selection",
		sources.comments,
		needed("Comment.anchorText, Document.data"),
		<p>
			At East Quay, <span className={styles.commentMark}>the gate closes five minutes early</span>.
			Bring your ticket.
		</p>,
	),
	block(
		"OL-90",
		"Comment",
		sources.comments,
		commentFact,
		<>
			<p>
				<span className={styles.commentMark} data-focus="true">
					{before}
				</span>
			</p>
			<CommentThread thread={question} />
		</>,
		wide,
	),
	block(
		"OL-91",
		"Add a comment",
		scene("Comments/CommentForm"),
		example,
		<CommentDraft
			mode="comment"
			person={rue}
			text="I can check the Sunday timetable."
			anchor={before}
		/>,
	),
	block(
		"OL-92",
		"Add a reply",
		scene("Comments/CommentForm"),
		example,
		<CommentDraft mode="reply" person={mira} text="I’ll add the departure time too." />,
	),
	block(
		"OL-93",
		"Mark as resolved",
		`${app}app/actions/definitions/comments.tsx`,
		example,
		<ThreadMenu resolved={false} />,
	),
	block(
		"OL-94",
		"Mark as unresolved",
		`${app}app/actions/definitions/comments.tsx`,
		example,
		<ThreadMenu resolved />,
	),
	block(
		"OL-95",
		"Highlight changes",
		scene("History/HighlightChangesControl"),
		needed("Revision.data for both versions"),
		<RevisionDiff change={change} />,
	),
	block(
		"OL-96",
		"Changes",
		scene("ChangesNavigation"),
		needed("Revision.data and change positions"),
		<ChangePosition current={1} total={2} />,
	),
	block(
		"OL-97",
		"Revision options",
		`${app}app/menus/RevisionMenu.tsx`,
		example,
		<RevisionCommands />,
	),
	block(
		"OL-98",
		"Highlight",
		sources.format,
		extra,
		<p>
			The gate closes at <Highlight>21:40</Highlight>, even on Sundays.
		</p>,
	),
	block(
		"OL-99",
		"Info notice",
		sources.insert,
		notices,
		<Notice type="info">The ferry runs every day.</Notice>,
	),
	block(
		"OL-100",
		"Tip notice",
		sources.insert,
		notices,
		<Notice type="tip">Use the second ramp if you have a bike.</Notice>,
	),
	block(
		"OL-101",
		"Warning notice",
		sources.insert,
		notices,
		<Notice type="warning">The west gate closes before the last boat.</Notice>,
	),
	block(
		"OL-102",
		"Success notice",
		sources.insert,
		notices,
		<Notice type="success">The step-free entrance is open again.</Notice>,
	),
	block(
		"OL-103",
		"Quote",
		sources.format,
		extra,
		<blockquote>We could see the boat. We couldn’t get through the gate.</blockquote>,
	),
	block("OL-104", "Todo list", sources.insert, extra, <TodoList items={tasks} />),
	block(
		"OL-105",
		"Tasks",
		component("DocumentTasks"),
		needed("Document.tasks.completed, total"),
		<>
			<TaskCount completed={0} total={3} />
			<TaskCount completed={2} total={3} />
			<TaskCount completed={3} total={3} />
		</>,
		{ compare: "checks", note: "These are tasks in the document." },
	),
	block("OL-106", "Table", sources.insert, extra, <DataTable {...routeTable} />, wide),
	block(
		"OL-107",
		"Toggle block",
		sources.toggle,
		extra,
		<ToggleBlock
			title="From the station"
			body="Take the exit beside the bakery. Follow the blue rail down to the quay."
			expanded={false}
		/>,
	),
	block(
		"OL-108",
		"Toggle block",
		sources.toggle,
		extra,
		<ToggleBlock
			title="From the station"
			body="Take the exit beside the bakery. Follow the blue rail down to the quay."
		/>,
	),
	block(
		"OL-109",
		"Code",
		sources.format,
		extra,
		<p>
			The stop code on the sign is <Code text="EQ-04" />.
		</p>,
	),
	block(
		"OL-110",
		"Headings",
		sources.style,
		extra,
		<div className={styles.prose}>
			<EditorHeading level={1} title="River crossings" />
			<EditorHeading level={2} title="East Quay" />
			<EditorHeading level={3} title="Last boarding" />
			<EditorHeading level={4} title="On Sundays" />
		</div>,
	),
	block(
		"OL-111",
		"Divider",
		sources.insert,
		extra,
		<div className={styles.prose}>
			<p>Eastbound</p>
			<hr />
			<p>Westbound</p>
		</div>,
	),
	block(
		"OL-112",
		"Insert",
		sources.insert,
		example,
		<CommandMenu title="Insert" selected="Todo list" />,
	),
	block("OL-113", "Notices", `${app}app/editor/menus/notice.tsx`, example, <NoticeMenu />),
	block("OL-114", "Formatting", `${app}app/editor/menus/formatting.tsx`, example, <Formatting />),
	block(
		"OL-115",
		"Placeholder",
		sources.template,
		example,
		<>
			<Formatting template />
			<p>
				Last boarding <span className={styles.placeholder}>Time the gate closes</span>
			</p>
		</>,
	),
	block(
		"OL-116",
		"Templates",
		`${app}app/menus/TemplatesMenu.tsx`,
		example,
		<TemplatePicker pages={templates} selected={template} />,
	),
	block(
		"OL-117",
		"Document options",
		sources.actions,
		example,
		<DocumentCommands starred={false} subscribed={false} />,
	),
	block(
		"OL-118",
		"Unsubscribe",
		sources.actions,
		example,
		<DocumentCommands starred={false} subscribed />,
	),
	block("OL-119", "Save draft", scene("Header"), example, <PageTools mode="new" />),
	block("OL-120", "Publish", scene("Header"), example, <PageTools mode="draft" />),
	block(
		"OL-121",
		"Done editing",
		scene("Header"),
		example,
		<PageTools mode="editing" editors={editors} />,
	),
	block("OL-122", "Share", scene("ShareButton"), example, <PageTools mode="read" publicLink />),
	block("OL-123", "Server connection lost", scene("ConnectionStatus"), example, <Offline />),
	block(
		"OL-124",
		"Passage",
		sources.style,
		needed("Excerpt text and heading path"),
		<Passage {...evidence.evidence} quote="21:40" />,
		wide,
	),

	view(
		"OL-125",
		"Documents",
		component("DocumentListItem"),
		pageFact,
		<DocumentRow item={{ ...row, nested: 2, tasks: { completed: 2, total: 3 } }} />,
		wide,
	),
	view(
		"OL-126",
		"Pinned",
		component("DocumentCard"),
		needed("Pin.documentId, Document.icon, updatedAt"),
		<PinnedDocuments documents={pins} />,
		wide,
	),
	view(
		"OL-127",
		"Document preview",
		component("HoverPreview/HoverPreviewDocument"),
		needed("Document.summary, ancestors, lastActivityByViewer"),
		<DocumentPreview
			page={{ ...ferry, summary: after }}
			path={path}
			activity="Viewed 5 minutes ago"
		/>,
	),
	view(
		"OL-128",
		"History",
		scene("History/History"),
		needed("Document events, revisions, actors and collaborators"),
		<RevisionHistory entries={revisions} selected={previous.id} />,
		{ note: "The newest version appears first." },
	),
	view(
		"OL-129",
		"Compare to",
		scene("History/HighlightChangesControl"),
		needed("Revision.data, createdAt, collaborators and document history"),
		<CompareVersions {...comparison} />,
		wide,
	),
	view(
		"OL-130",
		"Recent documents",
		component("DocumentListItem"),
		pageFact,
		<DocumentLibrary rows={recent} pins={[]} />,
		wide,
	),
	view(
		"OL-131",
		"Comments",
		sources.comments,
		needed("Document.data, Comment.anchorText, authors, replies and reactions"),
		<CommentedPage
			{...notes}
			reply={focusedReply}
			paragraph={
				<>
					<blockquote>We could see the boat. We couldn’t get through the gate.</blockquote>
					<p>
						Meet <Mention target={rue} /> by the ticket office.
					</p>
				</>
			}
		/>,
		wide,
	),
	view(
		"OL-132",
		"Document",
		scene("Editor"),
		needed("Document.data, ancestors, updates, comments and views"),
		<DocumentPage page={ferry}>
			<p>The last boat stops on both sides of the river.</p>
			<EditorHeading level={2} title="Last boarding" />
			<p>
				Be at the gate by <Highlight>21:40</Highlight>. The boat leaves at 21:45.
			</p>
			<DataTable {...routeTable} />
			<Notice type="tip">If you have a bike, use the second ramp.</Notice>
			<EditorHeading level={2} title="From the station" />
			<p>Take the exit beside the bakery. Follow the blue rail to the gate.</p>
			<p>
				For wheels or luggage, see <DocumentMention page={ramp} />.
			</p>
			<hr />
			<Backlinks documents={[crossings, quay]} />
		</DocumentPage>,
		wide,
	),
	view(
		"OL-133",
		"Comments on mobile",
		scene("Comments/Comments"),
		example,
		<MobileComments page={ferry} resolved threads={[finalThread]} paragraph={after} />,
		wide,
	),
	{
		id: parts.Preview.id,
		label: "Document preview",
		section: "compositions",
		source: parts.Preview.source,
		availability: available("ItemRef.title, container and ItemFacts.facts · state"),
		note: "The reference includes the collection, document title and current state.",
		wide: true,
		render: (register) => <NativePreview to={reference} register={register} />,
	},
	view(
		"OL-135",
		"Passage",
		sources.style,
		needed("Document passage, heading path and author"),
		<ReferencePage to={reference} facts={evidence}>
			<Passage {...evidence.evidence} quote="21:40" />
		</ReferencePage>,
		{ ...wide, note: "The excerpt leaves out the rest of the guide." },
	),
	view(
		"OL-136",
		"Notifications",
		component("Notifications/NotificationListItem"),
		needed("Notification.actor, document, collection, createdAt and comment"),
		<div className={styles.stack}>
			<Notification
				actor={sol}
				title={ferry.title}
				collection={field.name}
				time="10 minutes ago"
				action="resolved"
			/>
			<Notification
				actor={rue}
				title={ferry.title}
				collection={field.name}
				time="15 minutes ago"
				action="mention"
				text="Mira, Sunday is the same."
			/>
			<Notification
				actor={sol}
				title={ferry.title}
				collection={field.name}
				time="52 minutes ago"
				action="comment"
				text={question.root.text}
			/>
			<Notification
				actor={mira}
				title={ferry.title}
				collection={field.name}
				time="1 hour ago"
				action="share"
			/>
			<Notification
				actor={orin}
				title={quay.title}
				collection={field.name}
				time="1 day ago"
				action="access"
			/>
		</div>,
		wide,
	),
	life(
		"OL-137",
		"Resolved",
		sources.comments,
		resolutionFact,
		<Comments threads={[finalThread]} filter="Resolved" />,
		{
			note: "Sol reopened the thread to ask about Sundays. Rue checked the timetable before Sol resolved it again.",
		},
	),
	view(
		"OL-138",
		"Editing",
		scene("Header"),
		example,
		<div className={styles.stack}>
			<PageTools mode="editing" editors={editors} />
			<DocumentPage page={ferry}>
				<EditorHeading level={2} title="Last boarding" />
				<p className={styles.live}>
					Be at the <LiveSelection person={rue} text="gate" /> by 21:40.
				</p>
				<p className={styles.live}>
					The <LiveSelection person={sol} text="boat" /> leaves at 21:45.
				</p>
				<p className={styles.live}>
					<LiveSelection person={mira} text="On Sundays" /> the same rule applies.
				</p>
				<TodoList items={tasks} />
			</DocumentPage>
		</div>,
		wide,
	),
	life(
		"OL-139",
		"Move",
		component("DocumentExplorer/DocumentMove"),
		needed("Document.parentDocumentId, title and collection tree"),
		<CollectionTree collections={[beforeMove]} />,
		{ note: "The last ferry starts beside East Quay." },
	),
	life(
		"OL-140",
		"Document moved",
		component("DocumentExplorer/DocumentMove"),
		needed("Document.parentDocumentId, title and collection tree"),
		<>
			<CollectionTree collections={[afterMove]} />
			<Toast text="Document moved" />
		</>,
	),
	view(
		"OL-141",
		"History",
		scene("History/History"),
		needed("Document.data, archivedAt, events, revisions and people"),
		<div className={styles.split}>
			<DocumentPage page={{ ...ferry, notice: archived }}>
				<EditorHeading level={2} title="Last boarding" />
				<p>{after}</p>
				<DataTable {...routeTable} />
				<p>These times also apply on Sundays.</p>
			</DocumentPage>
			<RevisionHistory entries={retired} />
		</div>,
		{
			...wide,
			note: "The first draft, publication, access change, joint edit, move, Sunday edit and archive appear together.",
		},
	),
	life("OL-142", "Restored", sources.events, historyFact, <HistoryLine entry={restored} />),
	life(
		"OL-143",
		"Moved from trash",
		sources.events,
		historyFact,
		<HistoryLine entry={retrieved} />,
	),
	life(
		"OL-144",
		"Unpublished",
		sources.events,
		historyFact,
		<>
			<HistoryLine entry={unpublish} />
			<DocumentStatus state="DRAFT" />
		</>,
	),
	life(
		"OL-145",
		"Publish to web",
		component("Sharing/Document/PublicAccess"),
		needed("Share.sourceTitle, collectionId, url, published"),
		<Sharing audience={audience} members={permissions} access={inherited} />,
		{ note: "A shared collection gives public access to the document." },
	),
	block("OL-146", "Revision options", sources.history, example, <RevisionCommands licensed />, {
		note: "Some editions also let an editor rename or delete a revision.",
	}),
	block(
		"OL-147",
		"Add a comment",
		scene("Comments/CommentForm"),
		example,
		<CommentDraft mode="comment" person={mira} text="Has anyone walked the ramp yet?" />,
	),
	view(parts.Workspace.id, "Workspace", parts.Workspace.source, example, samples.Workspace, {
		note: parts.Workspace.hint,
		wide: true,
	}),
	view(
		parts.CommentedPage.id,
		"Commented page",
		parts.CommentedPage.source,
		example,
		samples.CommentedPage,
		{ note: parts.CommentedPage.hint, wide: true },
	),
	view(
		parts.DocumentLibrary.id,
		"Document library",
		parts.DocumentLibrary.source,
		example,
		samples.DocumentLibrary,
		{ note: parts.DocumentLibrary.hint, wide: true },
	),
	{
		id: parts.DocumentExcerpt.id,
		label: "Passage",
		section: "evidence",
		source: parts.DocumentExcerpt.source,
		availability: needed("Heading path, document text and selection"),
		wide: true,
		render: (register) => <DocumentExcerpt register={register} {...examples.DocumentExcerpt} />,
	},
	{
		id: parts.Evidence.id,
		label: "Document evidence",
		section: "evidence",
		source: parts.Evidence.source,
		availability: needed("Heading path, document text and selection"),
		wide: true,
		render: (register) => <NativeEvidence register={register} {...examples.Evidence} />,
	},
	brand(parts.Kind.id, "Kind", parts.Kind.source, example, samples.Kind, { note: parts.Kind.hint }),
	brand(parts.Badge.id, "Badge", parts.Badge.source, example, samples.Badge, {
		note: parts.Badge.hint,
	}),
	brand(parts.Button.id, "Button", parts.Button.source, example, samples.Button, {
		note: parts.Button.hint,
	}),
	brand(parts.Switch.id, "Switch", parts.Switch.source, example, samples.Switch, {
		note: parts.Switch.hint,
	}),
	brand(
		parts.KeyboardShortcut.id,
		"Keyboard shortcut",
		parts.KeyboardShortcut.source,
		example,
		samples.KeyboardShortcut,
		{ note: parts.KeyboardShortcut.hint },
	),
	brand(parts.Text.id, "Text", parts.Text.source, example, samples.Text, { note: parts.Text.hint }),
	brand(
		parts.EditorHeading.id,
		"Editor heading",
		parts.EditorHeading.source,
		example,
		samples.EditorHeading,
		{ note: parts.EditorHeading.hint },
	),
	brand(parts.TextColor.id, "Text color", parts.TextColor.source, example, samples.TextColor, {
		note: parts.TextColor.hint,
	}),
	brand(
		parts.Placeholder.id,
		"Placeholder",
		parts.Placeholder.source,
		example,
		samples.Placeholder,
		{ note: parts.Placeholder.hint },
	),
	brand(
		parts.DocumentLink.id,
		"Document link",
		parts.DocumentLink.source,
		example,
		samples.DocumentLink,
		{ note: parts.DocumentLink.hint },
	),
	brand(parts.Timestamp.id, "Timestamp", parts.Timestamp.source, example, samples.Timestamp, {
		note: parts.Timestamp.hint,
	}),
	brand(
		parts.ReadingTime.id,
		"Reading time",
		parts.ReadingTime.source,
		example,
		samples.ReadingTime,
		{ note: parts.ReadingTime.hint },
	),
	brand(parts.Counter.id, "Counter", parts.Counter.source, example, samples.Counter, {
		note: parts.Counter.hint,
	}),
	brand(parts.TeamLogo.id, "Team logo", parts.TeamLogo.source, example, samples.TeamLogo, {
		note: parts.TeamLogo.hint,
	}),
	brand(parts.PageIcon.id, "Page icon", parts.PageIcon.source, example, samples.PageIcon, {
		note: parts.PageIcon.hint,
	}),
	brand(parts.Avatar.id, "Avatar", parts.Avatar.source, example, samples.Avatar, {
		note: parts.Avatar.hint,
	}),
	brand(parts.Presence.id, "Presence", parts.Presence.source, example, samples.Presence, {
		note: parts.Presence.hint,
	}),
	brand(
		parts.LiveSelection.id,
		"Live selection",
		parts.LiveSelection.source,
		example,
		samples.LiveSelection,
		{ note: parts.LiveSelection.hint },
	),
	brand(
		parts.UnreadBadge.id,
		"Unread badge",
		parts.UnreadBadge.source,
		example,
		samples.UnreadBadge,
		{ note: parts.UnreadBadge.hint },
	),
	brand(
		parts.SearchHighlight.id,
		"Search highlight",
		parts.SearchHighlight.source,
		example,
		samples.SearchHighlight,
		{ note: parts.SearchHighlight.hint },
	),
	brand(parts.Progress.id, "Progress", parts.Progress.source, example, samples.Progress, {
		note: parts.Progress.hint,
	}),
	brand(
		parts.PlaceholderText.id,
		"Placeholder text",
		parts.PlaceholderText.source,
		example,
		samples.PlaceholderText,
		{ note: parts.PlaceholderText.hint },
	),
	block(
		parts.DocumentCard.id,
		"Document card",
		parts.DocumentCard.source,
		example,
		samples.DocumentCard,
		{ note: parts.DocumentCard.hint },
	),
	block(parts.Byline.id, "Byline", parts.Byline.source, example, samples.Byline, {
		note: parts.Byline.hint,
	}),
	block(
		parts.DocumentStats.id,
		"Document stats",
		parts.DocumentStats.source,
		example,
		samples.DocumentStats,
		{ note: parts.DocumentStats.hint },
	),
	block(parts.Insights.id, "Insights", parts.Insights.source, example, samples.Insights, {
		note: parts.Insights.hint,
	}),
	block(parts.ListState.id, "List state", parts.ListState.source, example, samples.ListState, {
		note: parts.ListState.hint,
	}),
	block(
		parts.CommentDrawer.id,
		"Comment drawer",
		parts.CommentDrawer.source,
		example,
		samples.CommentDrawer,
		{ note: parts.CommentDrawer.hint },
	),
	block(
		parts.PublicAccess.id,
		"Public access",
		parts.PublicAccess.source,
		example,
		samples.PublicAccess,
		{ note: parts.PublicAccess.hint },
	),
	block(
		parts.ShareSettings.id,
		"Share settings",
		parts.ShareSettings.source,
		example,
		samples.ShareSettings,
		{ note: parts.ShareSettings.hint },
	),
	block(parts.TableTools.id, "Table tools", parts.TableTools.source, example, samples.TableTools, {
		note: parts.TableTools.hint,
	}),
	block(parts.CodeBlock.id, "Code block", parts.CodeBlock.source, example, samples.CodeBlock, {
		note: parts.CodeBlock.hint,
	}),
	block(
		parts.ColorPalette.id,
		"Color palette",
		parts.ColorPalette.source,
		example,
		samples.ColorPalette,
		{ note: parts.ColorPalette.hint },
	),
	{
		id: parts.Surface.id,
		label: "Page background and text",
		section: "brand",
		availability: example,
		source: parts.Surface.source,
		render: (register) => <Surface register={register}>{after}</Surface>,
	},
] satisfies Piece[];

export const board = {
	adapter,
	prefix: "OL",
	summary:
		"Follow a ferry guide from draft to publication, revision and removal. Mira writes the guide. Sol asks when the gate closes. Rue checks the Sunday timetable.",
	pieces,
	flows: [
		{
			label: "Write and publish",
			transitions: [
				{ from: "OL-21", to: "OL-22", cause: "Mira names the draft." },
				{ from: "OL-22", to: "OL-23", cause: "Mira publishes it in Field notes." },
				{ from: "OL-23", to: "OL-24", cause: "Rue and Mira add the boarding time." },
				{ from: "OL-23", to: "OL-144", cause: "Mira unpublishes the document." },
			],
		},
		{
			label: "Archive and Trash",
			transitions: [
				{ from: "OL-24", to: "OL-25", cause: "Sol archives the old timetable." },
				{ from: "OL-25", to: "OL-142", cause: "Sol restores the guide from Archive." },
				{ from: "OL-142", to: "OL-26", cause: "Mira moves the guide to Trash." },
				{ from: "OL-26", to: "OL-143", cause: "Mira restores it before the deadline." },
				{ from: "OL-26", to: "OL-27", cause: "Mira permanently deletes the document." },
			],
		},
		{
			label: "Current document state",
			transitions: [
				{ from: "OL-28", to: "OL-29", cause: "Sol archives the guide." },
				{ from: "OL-29", to: "OL-28", cause: "Sol restores it." },
			],
		},
		{
			label: "A question on a sentence",
			transitions: [
				{ from: "OL-30", to: "OL-31", cause: "Mira answers and Rue offers to edit." },
				{ from: "OL-31", to: "OL-32", cause: "Sol checks the edit and resolves the thread." },
				{ from: "OL-32", to: "OL-33", cause: "Sol marks it unresolved to ask about Sundays." },
				{
					from: "OL-33",
					to: "OL-137",
					cause: "Rue confirms the times. Sol resolves the thread again.",
				},
			],
		},
		{
			label: "Create from a template",
			transitions: [
				{ from: "OL-34", to: "OL-35", cause: "Mira publishes the template in Field notes." },
				{ from: "OL-35", to: "OL-36", cause: "Mira starts a new document from the template." },
				{ from: "OL-36", to: "OL-23", cause: "Mira fills in the departure time and publishes." },
			],
		},
		{
			label: "Publish to web",
			transitions: [
				{ from: "OL-37", to: "OL-38", cause: "Mira turns on the public link." },
				{ from: "OL-38", to: "OL-37", cause: "Mira turns off public access." },
			],
		},
		{
			label: "Collection",
			transitions: [
				{ from: "OL-39", to: "OL-40", cause: "Mira archives Field notes." },
				{ from: "OL-40", to: "OL-39", cause: "Mira restores the collection." },
			],
		},
		{
			label: "Move a document",
			transitions: [
				{ from: "OL-139", to: "OL-140", cause: "Rue moves The last ferry under East Quay." },
				{ from: "OL-140", to: "OL-139", cause: "Rue moves it back under River crossings." },
			],
		},
		{
			label: "Revision history",
			transitions: [
				{
					from: "OL-41",
					to: "OL-42",
					cause: "Sol restores this revision. Outline saves a new version.",
				},
				{ from: "OL-41", to: "OL-43", cause: "Mira permanently deletes an older revision." },
			],
		},
	],
} satisfies Board;
