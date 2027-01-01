import { ChevronDownIcon, ChevronUpIcon, NoteIcon, DownloadIcon } from "@primer/octicons-react";
import { cn } from "cn";
import { useState } from "react";
import { Collapsible, CollapsibleContent } from "@/components/ui/collapsible";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubBlankslate } from "@/integrations/github/components/Blankslate";
import { Button } from "@/integrations/github/components/Button";
import { GitHubDiff } from "@/integrations/github/components/Diff";
import { Search } from "@/integrations/github/components/Search";
import { GitHubSegments } from "@/integrations/github/components/Segments";
import { GitHubLabels } from "@/integrations/github/examples/Planning";
import { GitHubFilesChanged } from "@/integrations/github/items/pull-request/FilesChanged";
import type { GitHubJobData } from "@/integrations/github/items/pull-request/Job";
import type { GitHubFile } from "@/integrations/github/items/repository/Repository";
import * as f from "./fixtures";
import s from "./Primer.module.css";

export const tree = [
	{ kind: "directory", depth: 0, name: "src" },
	{ kind: "file", depth: 1, name: "service-day.ts", change: "Modified", viewed: true },
	{ kind: "directory", depth: 0, name: "test" },
	{ kind: "file", depth: 1, name: "overnight.ts", change: "Added" },
	{ kind: "file", depth: 1, name: "schedule.csv", change: "Modified" },
] satisfies GitHubFile[];
export const job = {
	workflow: f.workflow.name,
	name: "timetable",
	state: "FAILURE",
	duration: "42s",
	steps: [
		{ name: "Set up job", state: "SUCCESS", duration: "2s" },
		{ name: "Check out the repository", state: "SUCCESS", duration: "1s" },
		{ name: "Run service day tests", state: "FAILURE", duration: "39s", log: f.log },
		{ name: "Upload timetable", state: "SKIPPED" },
		{ name: "Complete job", state: "SUCCESS" },
	],
} satisfies GitHubJobData;
export const annotation = {
	level: "FAILURE",
	check: f.failing[1].name,
	path: f.diff.location,
	line: 42,
	message: "The 03:00 sailing belongs to Tuesday. Received Monday instead.",
} as const;
export const place = {
	repository: f.repository,
	visibility: "Public",
	ref: f.pull.head,
	path: "src/service-day.ts",
} as const;
export const blocks = [
	{
		start: 40,
		lines: ["  const today = localDate()", "  const yesterday = previousDate(today)"],
		origin: {
			sha: "9fb0524",
			author: f.maintainer,
			when: "last week",
			subject: "Read the port time zone",
		},
	},
	{
		start: 42,
		lines: [f.thread.suggestion.after],
		origin: {
			sha: "8e9176a",
			author: f.author,
			when: "5 hours ago",
			subject: "Use the new day from 03:00",
		},
	},
	{
		start: 43,
		lines: ["  return departuresFor(serviceDay)", "}"],
		origin: {
			sha: "9fb0524",
			author: f.maintainer,
			when: "last week",
			subject: "Read the port time zone",
		},
	},
];
export function ButtonExamples() {
	const [expanded, setExpanded] = useState(false);
	return (
		<Collapsible open={expanded} onOpenChange={setExpanded} className={cn(s.base, s.stack)}>
			<div className={s.group}>
				<Button
					label={expanded ? "Hide details" : "Show details"}
					variant="primary"
					icon={expanded ? ChevronUpIcon : ChevronDownIcon}
					disclosure
				/>
				<Button label="Show summary" disabled />
				<Button label="Download" loading="Preparing download" icon={DownloadIcon} />
			</div>
			<CollapsibleContent keepMounted>
				{expanded && <p>The original comparison included the 03:00 sailing.</p>}
			</CollapsibleContent>
		</Collapsible>
	);
}
export function ButtonSizes() {
	const [expanded, setExpanded] = useState(false);
	const toggleNotes = () => setExpanded(!expanded);
	return (
		<Collapsible open={expanded} onOpenChange={setExpanded} className={cn(s.base, s.stack)}>
			<div className={s.group}>
				{(["small", "medium", "large"] as const).map((size) => (
					<Button
						key={size}
						size={size}
						icon={NoteIcon}
						label={expanded ? "Hide notes" : "Show notes"}
						onPress={toggleNotes}
					/>
				))}
				<Button label="Clear notes" variant="danger" disabled />
				<Button
					label={expanded ? "Close notes" : "View notes"}
					variant="outline"
					onPress={toggleNotes}
				/>
				<Button
					label={expanded ? "Collapse notes" : "Expand notes"}
					icon={expanded ? ChevronUpIcon : ChevronDownIcon}
					variant="invisible"
					iconOnly
					disclosure
				/>
			</div>
			<CollapsibleContent keepMounted>
				{expanded && <p>The times in the timetable use the port’s time zone.</p>}
			</CollapsibleContent>
		</Collapsible>
	);
}
export function SearchExample({ disabled = false }: { disabled?: boolean }) {
	const [value, setValue] = useState("");
	const items = f.labels.filter((label) => label.name.includes(value.toLowerCase().trim()));
	return (
		<div className={cn(s.base, s.stack)}>
			<Search disabled={disabled} label="Filter labels" value={value} onChange={setValue} />
			{items.length > 0 ? (
				<GitHubLabels labels={items} />
			) : (
				<GitHubBlankslate kind="search" title="No labels found" register="compact" />
			)}
		</div>
	);
}
export function LayoutExample() {
	const [layout, setLayout] = useState<"Unified" | "Split">("Unified");
	return (
		<div className={cn(s.base, s.stack)}>
			<GitHubSegments
				label="Diff view"
				options={["Unified", "Split"]}
				value={layout}
				onChange={setLayout}
			/>
			<GitHubDiff layout={layout === "Split" ? "split" : "unified"} diff={f.diff} />
		</div>
	);
}

export function ReviewExample({
	register,
	split = false,
}: {
	register: Register;
	split?: boolean;
}) {
	return (
		<GitHubFilesChanged
			register={register}
			work={f.earlierPull}
			earlierRevision={f.workflow.sha}
			tree={tree}
			viewed={1}
			layout={split ? "split" : "unified"}
			diffs={[
				{ ...f.diff, thread: f.thread },
				{
					location: "test/overnight.ts",
					text: "@@ -0,0 +1,3 @@\n+test('00:20', () => {\n+  expect(serviceDay(0)).toEqual(monday)\n+})",
					changes: { additions: 3, deletions: 0 },
				},
				{
					location: "test/schedule.csv",
					text: "@@ -6,2 +6,3 @@\n 23:40,North\n+00:20,North\n 03:00,West",
					changes: { additions: 1, deletions: 0 },
				},
			]}
		/>
	);
}
