import { z } from "zod";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import {
	codeCitationLocator,
	evidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { Call, Place } from "./review-call-types";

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

function Answer({ value }: { value: unknown }) {
	return (
		<>
			<CallValue value={value} />
			{[...quotes(value)].map(
				({ path, line, endLine, quote, source, change, by, label }, index) => {
					const def = evidenceSourceDef(source);
					const locator =
						def.locator === "code"
							? codeCitationLocator({ path, startLine: line, endLine })
							: (label ?? path);
					return (
						<figure className="mt-2 border-l pl-3" key={`${path}:${line}:${index}`}>
							<figcaption className="text-muted-foreground">
								{locator}
								{change && (
									<> · {{ added: "Added", removed: "Removed", unchanged: "Unchanged" }[change]}</>
								)}
								{by !== undefined && <> · Written by {by}</>}
							</figcaption>
							<blockquote className="whitespace-pre-wrap">{quote}</blockquote>
						</figure>
					);
				},
			)}
		</>
	);
}

export function ReviewCallDetail({ call }: { call: Call }) {
	const { asked, answer, refused, did, log, failure } = call;
	return (
		<dl className="min-w-0 space-y-3 border-l pl-4 text-sm wrap-anywhere [&_dt]:font-medium">
			<div>
				<dt>Times</dt>
				<dd>
					Asked <ReviewDayTime at={asDate(call.askedAt)} />
				</dd>
				{call.startedAt !== undefined && (
					<dd>
						Started <ReviewDayTime at={asDate(call.startedAt)} />
					</dd>
				)}
				{call.endedAt !== undefined && (
					<dd>
						Ended <ReviewDayTime at={asDate(call.endedAt)} />
					</dd>
				)}
			</div>
			{"prompt" in asked ? (
				<>
					<div>
						<dt>Prompt</dt>
						<dd className="whitespace-pre-wrap">{asked.prompt}</dd>
					</div>
					{asked.data !== undefined && (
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
								<dd key={`${title}:${index}`}>
									{title}
									<ul>
										{paths.map((path) => (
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
					<dd>{asked.practices.join(", ")}</dd>
					<dd>{asked.people.join(", ")}</dd>
					{asked.args !== undefined && (
						<dd>
							<CallValue value={asked.args} />
						</dd>
					)}
				</div>
			)}
			{answer !== undefined && (
				<div>
					<dt>Answer</dt>
					<dd>
						<Answer value={answer} />
					</dd>
				</div>
			)}
			{did && did.length > 0 && (
				<div>
					<dt>Tool calls</dt>
					{did.map(({ at, tool, on, failed }, index) => (
						<dd key={`${at}:${index}`}>
							<ReviewDayTime at={new Date(at)} /> · {tool} {on}
							{failed && " · Failed"}
						</dd>
					))}
				</div>
			)}
			{refused && refused.length > 0 && (
				<div>
					<dt>Refused answers</dt>
					{refused.map(({ at, answer: attempt, reason }, index) => (
						<dd key={`${at}:${index}`}>
							<ReviewDayTime at={new Date(at)} /> · {reason}
							<Answer value={attempt} />
						</dd>
					))}
				</div>
			)}
			{failure && (
				<div>
					<dt>Failure</dt>
					<dd>
						{failure.reason} · {failure.message}
						{failure.at !== undefined && <> · {failure.at}</>}
					</dd>
				</div>
			)}
			{log && log.length > 0 && (
				<div>
					<dt>Log</dt>
					{log.map(({ at, text }, index) => (
						<dd className="whitespace-pre-wrap" key={`${at}:${index}`}>
							<ReviewDayTime at={new Date(at)} /> · {text}
						</dd>
					))}
				</div>
			)}
			{call.tokens !== undefined && (
				<div>
					<dt>Tokens</dt>
					<dd>{formatNumber(call.tokens)}</dd>
				</div>
			)}
		</dl>
	);
}
