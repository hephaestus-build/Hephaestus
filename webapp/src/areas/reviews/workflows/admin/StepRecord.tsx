import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { questionText, sourceName, stepRecord, type Read } from "./run-evidence";
import { outcome, refusalReason, runReason } from "./run-history";

function FileName({ path }: { path: string }) {
	const name = sourceName(path);
	return name.length > 48 ? (
		<span title={path}>
			{name.slice(0, 17)}…{name.slice(-30)}
		</span>
	) : (
		name
	);
}

function Passages({
	pages,
}: {
	pages: { path: string; from: number; to: number; revision: string; text: string }[];
}) {
	return pages.map((item, index) => (
		<Collapsible key={`${item.path}-${item.from}-${index}`}>
			<CollapsibleSummary>
				<FileName path={item.path} /> ·{" "}
				{item.from === item.to ? `Line ${item.from}` : `Lines ${item.from}–${item.to}`}
			</CollapsibleSummary>
			<CollapsibleContent>
				<p className="text-muted-foreground">Revision {item.revision}</p>
				<pre className="overflow-auto whitespace-pre-wrap">{item.text}</pre>
			</CollapsibleContent>
		</Collapsible>
	));
}

/** The open list has every path. */
function fileNames(paths: string[]) {
	const names = paths.slice(0, 3).map((path) => sourceName(path).split("/").at(-1));
	return paths.length > 3 ? `${names.join(", ")} and ${paths.length - 3} more` : names.join(", ");
}

function Omissions({ gaps }: { gaps: Read["omitted"] }) {
	return gaps?.map(
		(gap, index) =>
			gap.source !== undefined && (
				<p key={index}>
					{gap.source} · {runReason(gap.reason)}
				</p>
			),
	);
}

function emptyText({ query, status, matches }: Pick<Read, "query" | "status" | "matches">) {
	return query.op === "search" && status === "complete" && matches === 0
		? "No matches."
		: "No passages recorded.";
}

function ReadReceipt({
	receipt,
	pages,
}: Extract<NonNullable<ReturnType<typeof stepRecord>>, { kind: "read" }>) {
	const { query, status, scanned, total, cursor, omitted } = receipt;
	const files = query.op === "source" && query.scope === "change" && scanned !== undefined;
	return (
		<section className="border-t py-2">
			<h3 className="font-medium">{questionText(query)}</h3>
			{files && (
				<p>
					{total == null ? scanned : `${scanned} of ${total}`}{" "}
					{(total ?? scanned) === 1 ? "file" : "files"}
				</p>
			)}
			{status !== "complete" &&
				(status === "partial" && cursor !== undefined ? (
					<p>More remained after this read.</p>
				) : (
					<p>Read status · {status}</p>
				))}
			<Omissions gaps={omitted} />
			{pages === undefined && <p>The text of this read was not kept.</p>}
			{pages?.length === 0 && <p>{emptyText(receipt)}</p>}
			{pages && <Passages pages={pages} />}
		</section>
	);
}

export function StepRecord({ value }: { value: string }) {
	const record = stepRecord(value);
	if (!record) {
		return <p>These details are unavailable.</p>;
	}
	if (record.kind === "read") {
		return (
			<div data-agent-hidden="" className="space-y-3 wrap-anywhere">
				<ReadReceipt {...record} />
			</div>
		);
	}
	if (record.kind === "log") {
		return (
			<p data-agent-hidden="" className="whitespace-pre-wrap">
				{record.text}
			</p>
		);
	}
	const verdict = outcome(record.answer?.outcome);
	return (
		<div data-agent-hidden="" className="space-y-3 wrap-anywhere">
			{!record.complete && <p>The full record of this answer was not kept.</p>}
			{verdict && <StatusBadge def={definitionFor(OUTCOME_DEFS, verdict)} />}
			{record.answer && <p>{record.answer.summary}</p>}
			{!record.answer && record.output !== undefined && (
				<pre className="whitespace-pre-wrap">
					{typeof record.output === "string"
						? record.output
						: JSON.stringify(record.output, null, 2)}
				</pre>
			)}
			{record.quotes.map((quote, index) => (
				<blockquote
					className="space-y-1 border-s-2 ps-3"
					key={`${quote.source}-${quote.from}-${index}`}
				>
					<p className="text-xs text-muted-foreground">
						{quote.path === undefined ? (
							"Source not in this record"
						) : (
							<FileName path={quote.path} />
						)}{" "}
						· {quote.diff === true && "Diff · "}
						{quote.from === quote.to ? `Line ${quote.from}` : `Lines ${quote.from}–${quote.to}`}
					</p>
					<pre className="whitespace-pre-wrap">{quote.quote}</pre>
				</blockquote>
			))}
			{record.turns === undefined && record.rejections.length > 0 && (
				<section className="space-y-1">
					<h3 className="font-medium">Rejected answers</h3>
					{record.rejections.map((item) => (
						<p key={item.attempt}>
							Answer {item.attempt} · {refusalReason(item.reason)}
							{item.field !== undefined && (
								<>
									{" "}
									· <code>{item.field}</code>
								</>
							)}
						</p>
					))}
				</section>
			)}
			{record.reads.map((read, index) => {
				const first = read.pages.filter((item) =>
					record.quotes.some(
						(q) =>
							q.source === item.source &&
							q.revision === item.revision &&
							q.from >= item.from &&
							q.to <= item.to,
					),
				);
				const rest = read.pages.filter((item) => !first.includes(item));
				const files = [...new Set(rest.map((item) => item.path))];
				const count = files.length;
				return (
					<section key={`${questionText(read.query)}-${index}`} className="border-t py-2">
						<h3 className="font-medium">{questionText(read.query)}</h3>
						{read.status !== "complete" && <p>Read status · {read.status}</p>}
						<Omissions gaps={read.omitted} />
						{read.pages.length === 0 && <p>{emptyText(read)}</p>}
						<Passages pages={first} />
						{count > 0 && (
							<Collapsible>
								<CollapsibleSummary>
									{count === 1 ? "1 file read" : `${count} files read`} · {fileNames(files)}
								</CollapsibleSummary>
								<CollapsibleContent>
									<Passages pages={rest} />
								</CollapsibleContent>
							</Collapsible>
						)}
					</section>
				);
			})}
			{record.turns?.map((turn, index) => (
				<Collapsible key={index}>
					<CollapsibleSummary>
						Turn {index + 1} · {turnLabel(turn)}
					</CollapsibleSummary>
					<CollapsibleContent>
						<h4>Instructions</h4>
						<pre className="whitespace-pre-wrap">{turn.instructions}</pre>
						{turn.answer !== undefined && (
							<>
								<h4>Answer</h4>
								<pre className="whitespace-pre-wrap">{turn.answer}</pre>
							</>
						)}
						{turn.rejected && (
							<p>
								{turn.rejected.field !== undefined && <code>{turn.rejected.field} · </code>}
								{turn.rejected.reason}
							</p>
						)}
					</CollapsibleContent>
				</Collapsible>
			))}
			{(record.turns?.length ?? 0) === 0 && record.prompt !== undefined && (
				<Collapsible>
					<CollapsibleSummary>Instructions</CollapsibleSummary>
					<CollapsibleContent>
						<p className="whitespace-pre-wrap">{record.prompt}</p>
					</CollapsibleContent>
				</Collapsible>
			)}
		</div>
	);
}

function turnLabel(turn: {
	rejected?: unknown;
	read?: Parameters<typeof questionText>[0];
	answer?: string;
}) {
	if (turn.rejected !== undefined) {
		return "Answer refused";
	}
	if (turn.read) {
		return questionText(turn.read);
	}
	return turn.answer === undefined ? "No usable reply" : "Answer";
}
