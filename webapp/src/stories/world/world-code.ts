import type { EvidenceLine, WorkChanges, WorkFile } from "@/api/types.gen";

import { createRandom } from "./world-random";
import type { World, WorldItem } from "./world-types";

/**
 * The code of a change: its commits and its files with the changed lines. The code of the
 * changes that a journey opens is written by hand. Every other change gets one or two files
 * from a small shelf and says that it holds more (`partial`).
 */
export interface WorldCommit {
	sha: string;
	message: string;
	authorId?: number;
	at: Date;
}

interface Patch {
	path: string;
	status: "modified" | "added" | "removed" | "renamed";
	/** `@@ old,new` starts a hunk. Then one line each: a space, `+` or `-`, and the text. */
	text: string;
}

function linesOf(text: string): EvidenceLine[] {
	const lines: EvidenceLine[] = [];
	let oldLine = 0;
	let newLine = 0;
	for (const row of text.split("\n")) {
		const start = /^@@ (?<old>\d+),(?<new>\d+)$/u.exec(row)?.groups;
		const sign = row.slice(0, 1);
		const body = row.slice(1);
		if (start !== undefined) {
			oldLine = Number(start.old);
			newLine = Number(start.new);
		} else if (sign === "+") {
			lines.push({ newLine, text: body });
			newLine += 1;
		} else if (sign === "-") {
			lines.push({ oldLine, text: body });
			oldLine += 1;
		} else {
			lines.push({ oldLine, newLine, text: body });
			oldLine += 1;
			newLine += 1;
		}
	}
	return lines;
}

function fileOf(patch: Patch, partial = false): WorkFile {
	const lines = linesOf(patch.text);
	return {
		path: patch.path,
		status: patch.status,
		additions: lines.filter((line) => line.oldLine === undefined).length,
		deletions: lines.filter((line) => line.newLine === undefined).length,
		lines,
		partial,
	};
}

/** The batch writer after the second commit: the check is at line 44. */
const WRITER_SECOND: Patch = {
	path: "src/ingest/batch_writer.py",
	status: "modified",
	text: `@@ 36,36
     def write_batch(self, batch: Batch) -> int:
         """Store the readings of one batch and return how many were stored."""
         stored = 0
+        seen: set[tuple[str, datetime]] = set()
+        dropped = 0
         for reading in batch.readings:
+            key = (reading.gauge_id, reading.measured_at)
+            # The batch already holds this reading: keep the first one.
+            if key in seen:
+                dropped += 1
+                continue
+            seen.add(key)
             self._session.add(reading.to_row())
             stored += 1
         self._session.commit()
+        if dropped:
+            log.info("batch %s: dropped %d readings", batch.id, dropped)
         return stored`,
};

/** The batch writer at the head: fourteen lines came in above, and the check is at line 58. */
const WRITER_HEAD: Patch = {
	path: "src/ingest/batch_writer.py",
	status: "modified",
	text: `@@ 17,17
 from tidewater.ingest.models import Batch, Reading
 from tidewater.storage import Session
 
+
+def reading_key(reading: Reading) -> tuple[str, datetime]:
+    """The identity of a reading: its gauge and its time.
+
+    A gauge sends its last batch again after a reconnect. Both copies
+    have the same gauge and the same time, and they can differ in the
+    sequence number that the gateway adds.
+    """
+    return (reading.gauge_id, reading.measured_at)
+
+
+def _log_dropped(batch: Batch, dropped: int) -> None:
+    if dropped:
+        log.info("batch %s: dropped %d readings it already held", batch.id, dropped)
 
 class BatchWriter:
     """Writes the readings of a batch in one transaction."""
@@ 36,50
     def write_batch(self, batch: Batch) -> int:
         """Store the readings of one batch and return how many were stored."""
         stored = 0
+        seen: set[tuple[str, datetime]] = set()
+        dropped = 0
         for reading in batch.readings:
+            key = reading_key(reading)
+            # The batch already holds this reading: keep the first one.
+            if key in seen:
+                dropped += 1
+                continue
+            seen.add(key)
             self._session.add(reading.to_row())
             stored += 1
         self._session.commit()
+        _log_dropped(batch, dropped)
         return stored`,
};

/** The test covers two batches with the same reading. No test sends it twice in one batch. */
const WRITER_TEST: Patch = {
	path: "tests/ingest/test_batch_writer.py",
	status: "modified",
	text: `@@ 71,71
     assert writer.write_batch(batch) == 3
     assert stored_readings(session) == 3
 
+
+def test_a_batch_that_arrives_again_is_stored_again(session, pier_gauge):
+    # Two batches are two transactions. The query that reads them is not
+    # part of this change.
+    writer = BatchWriter(session)
+    first = batch_of(pier_gauge, readings=3)
+    again = batch_of(pier_gauge, readings=3, start=first.readings[0].measured_at)
+
+    assert writer.write_batch(first) == 3
+    assert writer.write_batch(again) == 3
+
+
+def test_reading_key_ignores_the_gateway_sequence(pier_gauge):
+    one, other = two_readings(pier_gauge, same_time=True)
+    other.sequence = one.sequence + 1
+
+    assert reading_key(one) == reading_key(other)`,
};
const CHANGELOG: Patch = {
	path: "CHANGELOG.md",
	status: "modified",
	text: `@@ 5,5
 ## Unreleased
 
+- Ingest no longer stores a reading twice when a gauge sends a batch again after a reconnect.
 - The station page loads the last 24 hours first.
 `,
};

const STATION_GROUPS: Patch = {
	path: "src/ui/map/StationGroups.tsx",
	status: "added",
	text: `@@ 0,26
+export function StationGroups({ groups, onSelect }: StationGroupsProps) {
+	const map = useMap();
+	const visible = useMemo(
+		() => groups.filter((group) => map.bounds.intersects(group.bounds)),
+		[groups, map.bounds],
+	);
+
+	return (
+		<LayerGroup>
+			{visible.map((group) => (
+				<GroupMarker
+					key={group.id}
+					position={group.center}
+					count={group.stations.length}
+					onClick={() => onSelect(group)}
+				/>
+			))}
+			{visible.length === 0 ? <EmptyMapHint>No station group in this area.</EmptyMapHint> : null}
+		</LayerGroup>
+	);
+}`,
};
const STATION_GROUPS_TEST: Patch = {
	path: "src/ui/map/StationGroups.test.tsx",
	status: "added",
	text: `@@ 0,1
+import { render, screen } from "@testing-library/react";
+
+import { StationGroups } from "./StationGroups";
+import { harborGroups } from "./test-data";
+
+it("shows one marker for each group in view", () => {
+	render(<StationGroups groups={harborGroups} onSelect={() => undefined} />);
+
+	expect(screen.getAllByRole("button", { name: /stations/u })).toHaveLength(3);
+});`,
};

const STATION_LIST: Patch = {
	path: "src/ui/stations/StationList.tsx",
	status: "modified",
	text: `@@ 22,22
 			<Table.Head>
 				<Table.Column>Station</Table.Column>
 				<Table.Column>Gauges</Table.Column>
+				<Table.Column>Last reading</Table.Column>
 			</Table.Head>
 			<Table.Body>
 				{stations.map((station) => (
 					<Table.Row key={station.id}>
 						<Table.Cell>{station.name}</Table.Cell>
 						<Table.Cell>{station.gauges.length}</Table.Cell>
+						<Table.Cell>
+							{station.lastReadingAt === null ? "No reading yet" : <RelativeTime date={station.lastReadingAt} />}
+						</Table.Cell>
 					</Table.Row>
 				))}`,
};
const STATION_API: Patch = {
	path: "src/api/stations.ts",
	status: "modified",
	text: `@@ 9,9
 export interface Station {
 	id: string;
 	name: string;
 	gauges: Gauge[];
+	/** Null for a station that never sent a reading. */
+	lastReadingAt: Date | null;
 }`,
};

/** The shelf for every other change. */
const SHELF: Patch[] = [
	{
		path: "src/export/csv_writer.py",
		status: "modified",
		text: `@@ 88,88
     def write_row(self, reading: Reading) -> None:
-        self._out.write(f"{reading.gauge_id},{reading.measured_at},{reading.value}\\n")
+        measured = reading.measured_at.astimezone(self._zone).isoformat()
+        self._out.write(f"{reading.gauge_id},{measured},{reading.value}\\n")
 
     def close(self) -> None:
         self._out.flush()`,
	},
	{
		path: "src/alerts/rules.ts",
		status: "modified",
		text: `@@ 31,31
 export function matchingRules(reading: Reading, rules: Rule[]): Rule[] {
-	return rules.filter((rule) => rule.gaugeId === reading.gaugeId && reading.value > rule.above);
+	const matching = rules.filter(
+		(rule) => rule.gaugeId === reading.gaugeId && reading.value > rule.above,
+	);
+	// Two rules of one owner give one mail.
+	return uniqueBy(matching, (rule) => rule.ownerId);
 }`,
	},
	{
		path: "deploy/helm/templates/scheduler.yaml",
		status: "modified",
		text: `@@ 40,40
           ports:
             - name: http
               containerPort: 8080
+          readinessProbe:
+            httpGet:
+              path: /ready
+              port: http
+            periodSeconds: 10
           resources:
             requests:
               memory: 256Mi`,
	},
	{
		path: "docs/operations/scheduler.md",
		status: "added",
		text: `@@ 0,1
+# Run the scheduler locally
+
+The scheduler needs the database and nothing else.
+
+1. Start the database: \`make db\`.
+2. Run \`tw scheduler --once\` to run each due job one time.
+3. Read the result in \`var/log/scheduler.log\`.`,
	},
	{
		path: "src/ingest/retention.py",
		status: "modified",
		text: `@@ 54,54
     def run(self, station: Station) -> int:
-        oldest = min(reading.measured_at for reading in station.readings)
+        if not station.readings:
+            return 0
+        oldest = min(reading.measured_at for reading in station.readings)
         if oldest > self._keep_from:
             return 0
         return self._delete_before(station, self._keep_from)`,
	},
	{
		path: "src/api/pagination.ts",
		status: "added",
		text: `@@ 0,1
+export interface Page<T> {
+	items: T[];
+	next: string | null;
+}
+
+export function pageOf<T>(items: T[], size: number, cursor: number): Page<T> {
+	const end = cursor + size;
+	return { items: items.slice(cursor, end), next: end < items.length ? String(end) : null };
+}`,
	},
];

const MONDAY_COMMITS = [
	"fix(ingest): drop a reading that the batch already holds",
	"Count the dropped readings and log them",
	"Give the key of a reading a name",
];
const MESSAGES = [
	"Address the review",
	"Fix the lint findings",
	"Add a test for the empty case",
	"wip",
	"Rename for clarity",
	"Merge branch 'main' into the branch",
	"Update the snapshot",
	"Handle the missing value",
	"fix typo",
	"Move the helper next to its caller",
	"Apply the suggestion of the review",
	"Make the test independent of the clock",
];

/** The sha of the nth commit of a change, counted from 1. */
export function commitSha(world: World, itemId: string, number: number): string {
	const random = createRandom(world.seed).fork(`commit:${itemId}:${number}`);
	return Array.from({ length: 40 }, () => random.int(0, 15).toString(16)).join("");
}

/** When the commits of the Monday pull request were pushed, in minutes after it was opened. */
export const MONDAY_PUSHES = [0, 70, 3210];

/** The commits of a change, the oldest first. A change with many commits gives its last thirty. */
export function commitsOf(world: World, item: WorldItem): WorldCommit[] {
	if (item.kind !== "scm.pull_request") {
		return [];
	}
	const opened = item.createdAt.getTime();
	if (item.id === world.picks.mondayPullRequest) {
		return MONDAY_COMMITS.map((message, index) => ({
			sha: commitSha(world, item.id, index + 1),
			message,
			authorId: item.authorId,
			at: new Date(opened + (MONDAY_PUSHES[index] ?? 0) * 60_000),
		}));
	}
	const random = createRandom(world.seed).fork(`commits:${item.id}`);
	const count = Math.max(1, Math.min(30, item.commits));
	const end = Math.max(opened, (item.closedAt ?? item.updatedAt).getTime());
	const offsets = Array.from({ length: count - 1 }, () => random.next()).sort((a, b) => a - b);
	return [0, ...offsets].map((offset, index) => ({
		sha: commitSha(world, item.id, index + 1),
		message: index === 0 ? item.title.replace(/^Draft: /u, "") : random.pick(MESSAGES),
		authorId: item.authorId,
		at: new Date(opened + offset * (end - opened)),
	}));
}

function patchesOf(world: World, item: WorldItem): { patches: Patch[]; whole: boolean } {
	const { picks } = world;
	if (item.id === picks.mondayPullRequest) {
		return { patches: [WRITER_HEAD, WRITER_TEST, CHANGELOG], whole: true };
	}
	if (item.id === picks.feedbackPullRequest) {
		return { patches: [STATION_GROUPS, STATION_GROUPS_TEST], whole: false };
	}
	if (item.id === picks.mondaySecondPullRequest) {
		return { patches: [STATION_LIST, STATION_API], whole: true };
	}
	const random = createRandom(world.seed).fork(`files:${item.id}`);
	const first = random.int(0, SHELF.length - 1);
	const count = Math.min(item.changedFiles, random.int(1, 2));
	return {
		patches: SHELF.slice(first, first + count),
		whole: false,
	};
}

/** The changed files of a change at its head. `partial` says that the change holds more than is here. */
export function changesOf(world: World, item: WorldItem): WorkChanges | undefined {
	const commits = commitsOf(world, item);
	const head = commits.at(-1);
	if (head === undefined || !item.readable) {
		return undefined;
	}
	const { patches, whole } = patchesOf(world, item);
	return {
		baseSha: commitSha(world, item.id, 0),
		headSha: head.sha,
		files: patches.map((patch) => fileOf(patch)),
		partial: !whole,
	};
}

/** The changed files of the Monday pull request at an earlier commit: the file where the line was at 44. */
export function changesAt(world: World, item: WorldItem, sha: string): WorkChanges | undefined {
	if (item.id !== world.picks.mondayPullRequest || sha !== commitSha(world, item.id, 2)) {
		return undefined;
	}
	return {
		baseSha: commitSha(world, item.id, 0),
		headSha: sha,
		files: [fileOf(WRITER_SECOND)],
		partial: false,
	};
}

/** The sums of the handwritten code, for the row of the change. */
export function sizeOf(patches: "monday" | "second"): {
	additions: number;
	deletions: number;
	changedFiles: number;
} {
	const files = (
		patches === "monday" ? [WRITER_HEAD, WRITER_TEST, CHANGELOG] : [STATION_LIST, STATION_API]
	).map((patch) => fileOf(patch));
	let additions = 0;
	let deletions = 0;
	for (const file of files) {
		additions += file.additions ?? 0;
		deletions += file.deletions ?? 0;
	}
	return { additions, deletions, changedFiles: files.length };
}
