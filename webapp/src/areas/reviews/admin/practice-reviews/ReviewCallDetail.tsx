import { z } from "zod";
import type { ReviewCallDetail as CallDetail, Place } from "@/api/types.gen";
import {
	callContentMessage,
	REVIEW_CALL_REASONS,
} from "@/areas/reviews/vocabulary/review-call-defs";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	codeCitationLocator,
	evidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { type CallNames, personName, practiceName } from "./review-calls";
import { costText } from "./review-usage";
import { WorkflowFacts } from "./WorkflowFacts";

const placeSchema = z.object({
	source: z.string(),
	path: z.string(),
	line: z.number(),
	endLine: z.number(),
	quote: z.string(),
	label: z.string().optional(),
	by: z.string().optional(),
	change: z.enum(["added", "removed", "unchanged"]).optional(),
	call: z.string().optional(),
}) satisfies z.ZodType<Place>;

function* quotes(value: unknown): Generator<Place> {
	if (value === null || typeof value !== "object") {
		return;
	}
	if ("quote" in value) {
		const place = placeSchema.safeParse(value);
		if (place.success) {
			yield place.data;
			return;
		}
	}
	for (const child of Object.values(value)) {
		yield* quotes(child);
	}
}

function CallValue({ value }: { value: unknown }) {
	return (
		<pre className="wrap-anywhere whitespace-pre-wrap">
			{typeof value === "string" ? value : JSON.stringify(value, null, 2)}
		</pre>
	);
}

const resultSchema = z.object({
	outcome: z.string(),
	reason: z.string(),
	practice: z.string().optional(),
	person: z.string().nullish(),
	evidence: z.array(placeSchema).optional(),
	problems: z
		.array(
			z.object({
				what: z.string(),
				why: z.string().optional(),
				missing: z.string().optional(),
				severity: z.string(),
				evidence: z.array(placeSchema).optional(),
			}),
		)
		.optional(),
});
interface AnswerProps {
	value: unknown;
	names?: CallNames;
}

function Answer({ value, names }: AnswerProps) {
	const parsed = z
		.array(resultSchema)
		.nonempty()
		.safeParse(Array.isArray(value) ? value : [value]);
	if (!parsed.success) {
		const places = [...quotes(value)];
		if (places.length === 0) {
			return <CallValue value={value} />;
		}
		const text = JSON.stringify(
			value,
			(key: string, field: unknown) =>
				key === "by" && typeof field === "string" ? personName(field, names) : field,
			2,
		);
		return (
			<>
				<CallValue value={text} />
				<Quotes places={places} names={names} />
			</>
		);
	}
	return (
		<div className="space-y-3">
			{parsed.data.map(({ outcome, reason, practice, person, evidence, problems }, index) => (
				<div key={`${outcome}:${index}`} className="space-y-2">
					<div className="flex flex-wrap items-center gap-2">
						<StatusBadge def={definitionFor(OUTCOME_DEFS, outcome)} />
						{practice !== undefined && <span>{practiceName(practice, names)}</span>}
						{person != null && <span>{personName(person, names)}</span>}
					</div>
					<p>{reason}</p>
					<Quotes places={evidence} names={names} />
					{problems?.map(({ what, why, missing, severity, evidence: proof }, position) => (
						<div key={`${what}:${position}`}>
							<StatusBadge def={definitionFor(SEVERITY_DEFS, severity)} /> {what}
							{why !== undefined && <p>{why}</p>}
							{missing !== undefined && <p>{missing}</p>}
							<Quotes places={proof} names={names} />
						</div>
					))}
				</div>
			))}
			<Collapsible>
				<CollapsibleSummary>Raw JSON</CollapsibleSummary>
				<CollapsibleContent>
					<CallValue value={value} />
				</CollapsibleContent>
			</Collapsible>
		</div>
	);
}

function Quotes({ places, names }: { places?: Place[]; names?: CallNames }) {
	return places?.map(({ path, line, endLine, quote, source, change, by, label }, index) => {
		const def = evidenceSourceDef(source ?? "");
		const locator =
			def.locator === "code" && path !== undefined && line !== undefined
				? codeCitationLocator({ path, startLine: line, endLine })
				: (label ?? path ?? def.label);
		return (
			<figure className="mt-2 border-l pl-3" key={`${locator}:${line ?? ""}:${index}`}>
				<figcaption className="text-muted-foreground">
					{locator}
					{(change === "added" || change === "removed" || change === "unchanged") && (
						<> · {{ added: "Added", removed: "Removed", unchanged: "Unchanged" }[change]}</>
					)}
					{by !== undefined && <> · Written by {personName(by, names)}</>}
				</figcaption>
				<blockquote className="whitespace-pre-wrap">{quote}</blockquote>
			</figure>
		);
	});
}

export function ReviewCallDetail({
	state,
	names,
}: {
	state: PanelState<{ call: CallDetail }>;
	names?: CallNames;
}) {
	if (state.status === "loading") {
		return <p role="status">Loading call details…</p>;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load the call details"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { call } = state;
	const message = callContentMessage(call.contentState);
	if (message !== undefined) {
		return <p role="status">{message}</p>;
	}
	const failureLabel =
		call.failure && definitionFor(REVIEW_CALL_REASONS, call.failure.reason, undefined);
	const { asked, answer, refused, did, log, failure } = call;
	return (
		<dl className="min-w-0 space-y-3 border-l pl-4 text-sm wrap-anywhere [&_dt]:font-medium">
			{failure && (
				<div>
					<dt>Failure</dt>
					<dd>
						{failureLabel !== undefined && <>{failureLabel} · </>}
						{failure.message}
						{failure.at !== null && <> · {failure.at}</>}
					</dd>
				</div>
			)}
			<div>
				<dt>Times</dt>
				<dd>
					Asked <ReviewDayTime at={asDate(call.askedAt)} />
				</dd>
				{call.startedAt !== null && (
					<dd>
						Started <ReviewDayTime at={asDate(call.startedAt)} />
					</dd>
				)}
				{call.endedAt !== null && (
					<dd>
						Ended <ReviewDayTime at={asDate(call.endedAt)} />
					</dd>
				)}
			</div>
			{asked &&
				(asked.workflow === null ? (
					<>
						<div>
							<dt>Prompt</dt>
							<dd className="whitespace-pre-wrap">{asked.prompt}</dd>
						</div>
						{asked.data !== null && (
							<div>
								<dt>Data</dt>
								<dd>
									<CallValue value={asked.data} />
								</dd>
							</div>
						)}
						{asked.parts.length > 0 && (
							<div>
								<dt>Parts of the work</dt>
								{asked.parts.map(({ title, paths }, index) => (
									<dd key={`${title ?? ""}:${index}`}>
										{title}
										<ul>
											{paths?.map((path) => (
												<li key={path}>{path}</li>
											))}
										</ul>
									</dd>
								))}
							</div>
						)}
					</>
				) : (
					<div>
						<dt>Workflow</dt>
						<dd>{asked.workflow}</dd>
						<dd>{asked.practices.map((key) => practiceName(key, names)).join(", ")}</dd>
						<dd>{asked.people.map((id) => personName(id, names)).join(", ")}</dd>
						{asked.args !== null && (
							<dd>
								<CallValue value={asked.args} />
							</dd>
						)}
					</div>
				))}
			{asked?.truncated === true && (
				<div>
					<dt>Question</dt>
					<dd>Only part of the question was recorded.</dd>
				</div>
			)}
			{answer !== null && (
				<div>
					<dt>Answer</dt>
					<dd>
						<Answer names={names} value={answer} />
					</dd>
				</div>
			)}
			{call.facts && (
				<div>
					<dt>Workflow facts</dt>
					<dd>
						<WorkflowFacts facts={call.facts} />
					</dd>
				</div>
			)}
			{call.places.length > 0 && (
				<div>
					<dt>Quoted work</dt>
					<dd>
						<Quotes places={call.places} names={names} />
					</dd>
				</div>
			)}
			{did.length > 0 && (
				<div>
					<dt>Tool calls</dt>
					{did.map(({ at, tool, on, failed }, index) => (
						<dd key={`${at ?? ""}:${index}`}>
							<ReviewDayTime at={at === undefined ? undefined : new Date(at)} /> · {tool} {on}
							{failed === true && " · Failed"}
						</dd>
					))}
				</div>
			)}
			{refused.length > 0 && (
				<div>
					<dt>Refused answers</dt>
					{refused.map(({ at, answer: attempt, reason }, index) => (
						<dd key={`${at}:${index}`}>
							<ReviewDayTime at={new Date(at)} /> · {reason}
							<Answer names={names} value={attempt} />
						</dd>
					))}
				</div>
			)}
			{log.length > 0 && (
				<div>
					<dt>Log</dt>
					{log.map(({ at, text }, index) => (
						<dd className="whitespace-pre-wrap" key={`${at ?? ""}:${index}`}>
							<ReviewDayTime at={at === undefined ? undefined : new Date(at)} /> · {text}
						</dd>
					))}
				</div>
			)}
			{/* A workflow asks no model itself: its zeros would hide what its agents used. */}
			{call.kind === "AGENT" && (
				<>
					{call.modelCalls !== null && (
						<div>
							<dt>Model calls</dt>
							<dd>{formatNumber(call.modelCalls)}</dd>
						</div>
					)}
					{call.inputTokens !== null && (
						<div>
							<dt>Input tokens</dt>
							<dd>{formatNumber(call.inputTokens)}</dd>
						</div>
					)}
					{call.cachedTokens !== null && (
						<div>
							<dt>Cached tokens</dt>
							<dd>{formatNumber(call.cachedTokens)}</dd>
						</div>
					)}
					{call.outputTokens !== null && (
						<div>
							<dt>Output tokens</dt>
							<dd>{formatNumber(call.outputTokens)}</dd>
						</div>
					)}
				</>
			)}
			{call.cost && (
				<div>
					<dt>Cost</dt>
					<dd>{costText(call.cost, null)}</dd>
				</div>
			)}
		</dl>
	);
}
