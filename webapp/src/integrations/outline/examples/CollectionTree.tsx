import type { OutlineCollection } from "@/api/types.gen";
import { Counter } from "@/integrations/outline/components/Counter";
import {
	Document,
	EmptyDocument,
	Expanded,
	Collapsed,
	Plus,
	More,
	Archive,
	Trash,
	Drafts,
	Starred,
	Search,
	Home,
} from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { TeamLogo } from "./TeamLogo";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface Page {
	title: string;
	emoji?: string;
	empty?: boolean;
}

export function PageIcon({ page, size = iconSize.regular }: { page: Page; size?: number }) {
	if (hasText(page.emoji)) {
		return (
			<span aria-hidden className={styles.emoji} style={{ "--emoji-size": `${size * 0.8}px` }}>
				{page.emoji}
			</span>
		);
	}
	const Icon = page.empty === true ? EmptyDocument : Document;
	return <Icon size={size} className={styles.muted} />;
}

export type Book = Pick<OutlineCollection, "color" | "icon"> & { name?: string; private?: boolean };
export function CollectionHeading({
	collection,
}: {
	collection: Book & Pick<OutlineCollection, "description" | "documentCount">;
}) {
	return (
		<div className={styles.collection}>
			<span className={styles.row}>
				<OutlineCollectionIcon {...collection} />
				<strong>
					<bdi>{collection.name ?? "Collection"}</bdi>
				</strong>
			</span>
			{hasText(collection.description) && <p dir="auto">{collection.description}</p>}
			<span className={styles.meta}>
				{formatNumber(collection.documentCount)}{" "}
				{collection.documentCount === 1 ? "document" : "documents"}
			</span>
		</div>
	);
}

export interface Branch extends Page {
	draft?: boolean;
	current?: boolean;
	children?: readonly Branch[];
	collapsed?: boolean;
}

function Branches({
	nodes,
	showDisclosure = false,
}: {
	nodes: readonly Branch[];
	showDisclosure?: boolean;
}) {
	return (
		<ul className={styles.branches}>
			{nodes.map((node) => {
				const label = (
					<>
						<bdi>{node.title || "Untitled"}</bdi>
						{node.draft === true && <span className="sr-only">Draft</span>}
						{node.current === true && (
							<>
								<span className="sr-only">Current page</span>
								<More size={iconSize.action} />
							</>
						)}
					</>
				);
				const row = {
					className: styles.treeRow,
					"data-draft": node.draft,
					"data-active": node.current,
				};
				return (
					<li key={node.title}>
						{node.children !== undefined && node.children.length > 0 ? (
							<details
								open={node.collapsed !== true}
								className={styles.branch}
								data-disclose={showDisclosure}
							>
								<summary {...row}>
									<Collapsed size={iconSize.action} className={styles.caret} />
									{hasText(node.emoji) && <PageIcon page={node} size={iconSize.inline} />}
									{label}
								</summary>
								<Branches nodes={node.children} showDisclosure={showDisclosure} />
							</details>
						) : (
							<div {...row}>
								<PageIcon page={node} size={iconSize.inline} />
								{label}
							</div>
						)}
					</li>
				);
			})}
		</ul>
	);
}

export function CollectionTree({
	collections,
	showDisclosure,
}: {
	showDisclosure?: boolean;
	collections: readonly (Book & { documents?: readonly Branch[] })[];
}) {
	return (
		<div className={styles.sidebar}>
			<div className={styles.sectionLabel}>
				Collections <Plus size={iconSize.metadata} />
			</div>
			{collections.map((book) => (
				<div key={book.name}>
					<div className={styles.treeRow}>
						{book.documents ? (
							<span role="img" aria-label="Expanded">
								<Expanded size={iconSize.action} />
							</span>
						) : (
							<span role="img" aria-label="Collapsed">
								<Collapsed className={styles.closed} size={iconSize.action} />
							</span>
						)}
						<OutlineCollectionIcon {...book} expanded={Boolean(book.documents)} />
						<bdi>{book.name}</bdi>
					</div>
					{book.documents && <Branches nodes={book.documents} showDisclosure={showDisclosure} />}
				</div>
			))}
		</div>
	);
}

export function WorkspaceSidebar({
	workspace,
	drafts,
	starred,
	collections,
	logo,
}: {
	workspace: string;
	drafts: number;
	starred: readonly Branch[];
	collections?: readonly Book[];
	logo?: string;
}) {
	return (
		<div className={styles.sidebar}>
			<div className={styles.workspace}>
				<TeamLogo name={workspace} emoji={logo} />
				<strong>{workspace}</strong>
				<Expanded size={iconSize.action} />
			</div>
			<div className={styles.treeRow}>
				<Home />
				Home
			</div>
			<div className={styles.treeRow}>
				<Search />
				Search
			</div>
			<div className={styles.treeRow}>
				<Drafts />
				Drafts{" "}
				<span className={styles.push}>
					<Counter count={drafts} label="Drafts" />
				</span>
			</div>
			{starred.length > 0 && (
				<details className={styles.sidebarGroup} open>
					<summary>
						<Expanded size={iconSize.disclosure} />
						<Starred size={iconSize.metadata} /> Starred
					</summary>
					<Branches nodes={starred} />
				</details>
			)}
			{collections !== undefined && collections.length > 0 && (
				<details className={styles.sidebarGroup} open>
					<summary>
						<Expanded size={iconSize.disclosure} />
						Collections <Plus className={styles.push} size={iconSize.metadata} />
					</summary>
					{collections.map((book) => (
						<div key={book.name} className={styles.treeRow}>
							<span role="img" aria-label="Collapsed">
								<Collapsed className={styles.closed} size={iconSize.action} />
							</span>
							<OutlineCollectionIcon {...book} />
							<bdi>{book.name}</bdi>
						</div>
					))}
				</details>
			)}
			<div className={styles.bottomActions}>
				<div className={styles.treeRow}>
					<Archive />
					Archive
				</div>
				<div className={styles.treeRow}>
					<Trash />
					Trash
				</div>
			</div>
		</div>
	);
}

export function DocumentPath({
	path,
	collection,
}: {
	path: readonly string[];
	collection?: Pick<Book, "icon" | "color" | "name">;
}) {
	const collapsed = path.length > 3;
	return (
		<span className={styles.path}>
			{path.map((part, index) => {
				if (collapsed && index > 0 && index < path.length - 1) {
					return index === 1 ? (
						<bdi key={index} title={path.slice(1, -1).join(" / ")}>
							<span className="sr-only">{path.slice(1, -1).join(" / ")}</span>
							<More size={iconSize.action} />
						</bdi>
					) : null;
				}
				return (
					<bdi key={index}>
						{index === 0 && collection && <OutlineCollectionIcon {...collection} expanded />}
						{part}
					</bdi>
				);
			})}
		</span>
	);
}

export function DocumentMention({ page }: { page: Page }) {
	return (
		<span className={styles.mention}>
			<PageIcon page={page} size={iconSize.metadata} />
			<bdi>{page.title}</bdi>
		</span>
	);
}

export function Backlinks({ documents }: { documents: readonly Page[] }) {
	return (
		<div className={styles.backlinks}>
			<strong>Backlinks</strong>
			{documents.map((page) => (
				<div className={styles.row} key={page.title}>
					<PageIcon page={page} />
					<bdi>{page.title}</bdi>
				</div>
			))}
		</div>
	);
}
