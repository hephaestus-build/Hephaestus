import { lazy, type ComponentType, type ReactElement, type ReactNode } from "react";
import type {
	GetWorkItemResponse,
	SourceOccurrence,
	WorkItem,
	WorkItemPage,
	WorkNoun,
	VisibleReference,
	WorkDiscussions,
} from "@/api/types.gen";
import type { Glyph } from "@/components/patterns/status/status-def";
import type { SettingId, SettingWords } from "@/domain/navigation/settings-pages";
import type { NativeProps } from "./native";
import type { CitationViews } from "./views";
import type { WorkListItem, WorkPerson } from "./work-list-item";

export type Prefix = "GH" | "GL" | "SL" | "OL" | "FG";
export type PieceId = `${Prefix}-${number}`;
export type Section =
	| "brand"
	| "kinds"
	| "lifecycle"
	| "activities"
	| "people"
	| "references"
	| "evidence"
	| "compositions";
export type Register = "native" | "compact";
export type Comparison = "waiting" | "done" | "comment" | "checks" | "people";
export type Availability =
	| { status: "available"; field: string }
	| { status: "needed"; field: string }
	| { status: "example" };

export type { Glyph } from "@/components/patterns/status/status-def";
export interface NativeState {
	label: string;
	icon: Glyph;
	/** Scoped utility or CSS module class for the foreground, including dark mode. */
	ink: string;
}
interface NativeViews {
	citations: CitationViews;
	NativePreview: ComponentType<NativeProps>;
	NativeEvidence: ComponentType<NativeProps>;
}

export function nativeViews(load: () => Promise<NativeViews>) {
	return {
		citations: async () => {
			const { citations } = await load();
			return citations;
		},
		preview: lazy(async () => {
			const { NativePreview } = await load();
			return { default: NativePreview };
		}),
		evidence: lazy(async () => {
			const { NativeEvidence } = await load();
			return { default: NativeEvidence };
		}),
	};
}

export interface WorkColumn {
	key: string;
	label: string;
	render: (cell: {
		item: WorkListItem;
		title: () => ReactElement | null;
		people: (role: WorkPerson["role"]) => ReactElement | null;
		time: (value: Date | undefined) => ReactElement | null;
	}) => ReactElement | string | null;
}

export interface ActivityMeasure {
	common?: "change" | "review" | "issue";
	/** Native type key, for example gitlab.merge_request. */
	key: string;
	/** Kind on the API reference, for example github.pull_request. */
	kind: string;
	label: string;
	/** Codes understood by this tool’s artwork. An empty list means no native lifecycle. */
	states: readonly string[];
	columns?: readonly WorkColumn[];
}

/** What the first load holds of a tool, because every page can draw it. Keep each view out of it. */
export interface Tool {
	provider: string;
	name: string;
	mark: Glyph;
	order?: number;
	/** This site is implicit when the tool is named. Keep the host for every other installation. */
	publicHost?: string;
	evidenceKinds?: { change: string; issue: string };
	/** A page can name these without workspace options. The labels confer no capabilities. */
	nouns?: ReadonlyMap<string, WorkNoun>;
	/** Other names that open the tool in Integrations. */
	connectionKeywords?: readonly string[];
	/** The settings of a person that exist because of this tool, by the fragment of their address. */
	settings?: Partial<Record<SettingId, SettingWords>>;
	/** Internal storage states need not be states in the tool. */
	hideState?: (kind: string, code: string) => boolean;
	/** The address of a smaller picture, for a picture that the tool serves in sizes. Absent for any other address. */
	pictureOfSize?: (address: URL, pixels: number) => string | undefined;
}

/** How a tool draws the content of one item, and what that content says about it. */
export interface NativeDetail {
	renderItem?: (parts: ItemParts) => ReactElement;
	renderPart?: (anchor: string, parts: ItemParts) => ReactElement | undefined;
	historyDetails?: ReactElement;
	discussions?: WorkDiscussions;
	shownCommit?: string;
	work?: WorkItem;
}

/** An item as its tool's own read answers it: the part that all tools share, and the tool's content. */
export interface OwnItem extends WorkItemPage {
	history: SourceOccurrence[];
	earlier?: boolean;
	detail: (level: 2 | 3) => NativeDetail;
	partLabel?: (anchor: string) => string | null;
}

/**
 * A tool's own read of an item, at the tool's address. The answer holds everything the page shows. The extension loads
 * this module without the web client, so a tool imports its read only when the page asks.
 */
export type OwnItemRead = (
	path: { workspaceSlug: string; itemId: string },
	signal: AbortSignal,
	type?: string,
) => Promise<OwnItem>;

/** What the page of one tool under Work lists. A tool without one has the list that all tools share. */
export type WorkPage = "documents" | "threads" | "boards";

/** A filter of Work by a noun of one tool, as an address names it. */
export type WorkFilter = "repository" | "team" | "project" | "group";

export interface LibraryAdapter extends Tool, Partial<ReturnType<typeof nativeViews>> {
	workPage?: WorkPage;
	workLink?: (workspaceSlug: string, href: string, label: ReactNode) => ReactElement | undefined;
	memberAccess?: {
		Panel: ComponentType<{
			workspaceSlug: string;
			connectionId: number;
			onChange: () => Promise<unknown>;
		}>;
		finish: (params: URLSearchParams) => Promise<string | undefined>;
	};
	/** The filters that Work offers while this is its one tool, in their order. */
	workFilters?: readonly WorkFilter[];
	item?: OwnItemRead;
	partLabel?: (anchor: string, response: GetWorkItemResponse) => string | null;
	activityMeasures?: readonly ActivityMeasure[];
	/** Plain-text copies use these counts without loading the tool’s views. */
	activityNouns?: ReadonlyMap<string, WorkNoun>;
	scopeKind?: string;
	/** The tool’s word for the places that hold its work, in the plural: "Repositories", "Channels". */
	places?: string;
	/** A product can name a specific editor for its own work links. */
	openIn?: (kind: string) => string | undefined;
}

export interface NativeActivity {
	label: string;
	icon: Glyph;
	noun: WorkNoun;
	decisive: boolean;
}

export interface ItemLinks {
	partLink?: (anchor: string) => ReactElement;
	checkLink?: (id: string) => ReactElement;
	/** A piece of work by its id, with its type as the tools name it where the row knows it. */
	itemLink?: (id: string, type?: string) => ReactElement;
	personLink?: (key: string) => ReactElement;
}

/** The integration places the review and navigation in the native reading order. */
export interface ItemParts extends ItemLinks {
	density: "level" | "page";
	reference: VisibleReference;
	level: 2 | 3;
	asOf: Date;
	revision?: string;
	review?: ReactElement;
	links?: ReactElement;
	history?: ReactElement;
	open?: ReactElement;
}

/** Why work waits for its reader: a review is asked of them, or their own work came back or is approved. */
export type WorkReason = "requests" | "changes" | "failed" | "approved";

export interface NativeWorkProps extends Pick<ItemLinks, "personLink"> {
	item: WorkListItem;
	reference: VisibleReference;
	size: "reference" | "row";
	link?: ReactElement;
	hidePlace?: boolean;
	/** The tool draws it as its own state, beside the number. */
	reason?: WorkReason;
	aside?: ReactNode;
}

export interface NativeSourceProps extends Omit<NativeWorkProps, "item"> {
	listed?: WorkListItem;
}

export interface Artwork {
	sourceSummary?: ComponentType<NativeSourceProps>;
	workSummary?: ComponentType<NativeWorkProps>;
	workDetail?: (response: GetWorkItemResponse, level: 2 | 3) => NativeDetail | undefined;
	activity?: (kind: string) => NativeActivity | undefined;
	/** The tool names a person by the login, not by the full name, beside what they did. */
	namesByLogin?: boolean;
	kind?: (kind: string, traits?: readonly { code: string }[]) => Glyph | undefined;
	/** Receives only a confirmed provider's work. Return undefined for states you do not own. */
	state?: (kind: string, state: string) => NativeState | undefined;
}
export interface Piece {
	id: PieceId;
	section: Section;
	/** Exact name in the tool. */
	label: string;
	/** Official URL. */
	source: string;
	availability: Availability;
	/** One short sentence when the example needs context. */
	note?: string;
	/** Set for at least one piece per relevant comparison. */
	compare?: Comparison;
	/** Wide for a row, evidence panel or other composition. */
	wide?: boolean;
	/** Both registers show the same typed facts. */
	render: (register: Register) => ReactNode;
}
export interface Transition {
	from: PieceId;
	to: PieceId;
	/** A short active sentence that names the actor and action. */
	cause: string;
}
export interface Board {
	adapter: LibraryAdapter;
	prefix: Prefix;
	/** Short description of the story the examples tell. */
	summary: string;
	pieces: readonly Piece[];
	/** Group independent lifecycles. The shared renderer draws these from your actual pieces. */
	flows: readonly { label: string; transitions: readonly Transition[] }[];
}
