import type { Glyph } from "@/domain/integrations/contract/define-integration";
import type { Person } from "@/integrations/outline/components/Avatar";
import { AvatarStack } from "@/integrations/outline/components/AvatarStack";
import { Switch } from "@/integrations/outline/components/Switch";
import {
	Archive,
	CaretDown,
	CaretUp,
	Cross,
	Edit,
	More,
	Move,
	Publish,
	Restore,
	Trash,
	Unpublish,
	User,
} from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { formatNumber } from "@/lib/numbers";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export const historyEvents = {
	"documents.publish": { action: "published", icon: Publish },
	"documents.unpublish": { action: "unpublished", icon: Unpublish },
	"documents.archive": { action: "archived", icon: Archive },
	"documents.unarchive": { action: "restored", icon: Restore },
	"documents.delete": { action: "deleted", icon: Trash },
	"documents.restore": { action: "moved from trash", icon: Restore },
	"documents.move": { action: "moved", icon: Move },
	"documents.add_user": { action: "added", icon: User },
	"documents.remove_user": { action: "removed", icon: Cross },
} satisfies Record<string, { action: string; icon: Glyph }>;

interface Authorship {
	time: string;
	via?: "API" | "MCP";
}
type Membership = "documents.add_user" | "documents.remove_user";
export type HistoryEvent = Authorship & { actor: string } & (
		| { event: Membership; person: string }
		| { event: Exclude<keyof typeof historyEvents, Membership> }
	);
export type Revision = Authorship & {
	id: string;
	version: "current" | "previous";
	editors: readonly [Person, ...Person[]];
};
export type HistoryEntry = HistoryEvent | Revision | { version: "deleted"; time: string };

export function HistoryLine({ entry }: { entry: HistoryEntry }) {
	if ("version" in entry && entry.version === "deleted") {
		return (
			<div className={styles.historyLine}>
				<Trash />
				<span>Revision deleted · {entry.time}</span>
			</div>
		);
	}
	const via = entry.via ? ` via ${entry.via}` : "";
	if ("event" in entry) {
		const { action, icon: Icon } = historyEvents[entry.event];
		return (
			<div className={styles.historyLine}>
				<Icon />
				<span>
					<bdi>{entry.actor}</bdi> {action}
					{"person" in entry && (
						<>
							{" "}
							<bdi>{entry.person}</bdi>
						</>
					)}
					{via} · {entry.time}
				</span>
			</div>
		);
	}
	const { editors } = entry;
	const by =
		editors.length > 2
			? `${formatNumber(editors.length)} people`
			: editors.map((person) => person.name).join(" and ");
	return (
		<div className={styles.revision}>
			<AvatarStack people={editors} />
			<div>
				<strong>{entry.time}</strong>
				<div className={styles.meta}>
					{entry.version === "current" ? `Current version · ${by}` : `${by} edited`}
					{entry.version === "previous" && via}
				</div>
			</div>
			<More className={styles.muted} size={iconSize.action} />
		</div>
	);
}

export interface Change {
	before: string;
	removed: string;
	inserted: string;
	after: string;
}

export function RevisionDiff({
	change,
	focus,
}: {
	change: Change;
	focus?: "inserted" | "removed";
}) {
	return (
		<p className={styles.diff} dir="auto">
			{change.before}
			{change.removed && (
				<del data-active={focus === "removed"}>
					{focus === "removed" && <span className="sr-only">Selected deletion </span>}
					{change.removed}
				</del>
			)}
			{change.inserted && (
				<ins data-active={focus === "inserted"}>
					{focus === "inserted" && <span className="sr-only">Selected insertion </span>}
					{change.inserted}
				</ins>
			)}
			{change.after}
		</p>
	);
}

export function RevisionHistory({
	entries,
	selected,
}: {
	entries: readonly HistoryEntry[];
	selected?: string;
}) {
	return (
		<div className={styles.history}>
			<strong>History</strong>
			<div className={styles.compare}>
				<div className={styles.between}>
					<span>Highlight changes</span>
					<Switch checked={selected !== undefined} label="Highlight changes" />
				</div>
				{selected !== undefined && (
					<div className={styles.between}>
						<strong>Compare to</strong>
						<span className={styles.row}>
							Previous version
							<CaretDown size={iconSize.disclosure} />
						</span>
					</div>
				)}
			</div>
			{entries.length === 0 ? (
				<p className={styles.muted}>No history yet</p>
			) : (
				<ol>
					{entries.map((entry, index) => (
						<li data-active={"id" in entry && entry.id === selected} key={index}>
							{"id" in entry && entry.id === selected && (
								<span className="sr-only">Selected revision </span>
							)}
							<HistoryLine entry={entry} />
						</li>
					))}
				</ol>
			)}
		</div>
	);
}

export function ChangePosition({ current, total }: { current?: number; total: number }) {
	if (total <= 0) {
		return null;
	}
	return (
		<div className={styles.changePosition}>
			<span>
				{current !== undefined && current > 0 && current <= total && (
					<>{formatNumber(current)} of </>
				)}
				{formatNumber(total)} {total === 1 ? "change" : "changes"}
			</span>
			<span role="img" aria-label="Previous change">
				<CaretUp />
			</span>
			<span role="img" aria-label="Next change">
				<CaretDown />
			</span>
		</div>
	);
}

const recordedEvents = { published: Publish, updated: Edit, archived: Archive } satisfies Record<
	string,
	Glyph
>;
export function RecordedEvent({
	event,
	page,
	time,
}: {
	event: keyof typeof recordedEvents;
	page: string;
	time: string;
}) {
	const Icon = recordedEvents[event];
	return (
		<div className={styles.historyLine}>
			<Icon />
			<span>
				<strong>
					<bdi>{page}</bdi>
				</strong>{" "}
				{event} · {time}
			</span>
		</div>
	);
}
