import { HttpResponse, http, type JsonBodyType } from "msw";

import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";

export type Answer = (request: Request) => Response | Promise<Response>;

/** Answers with what the test last chose in `answer`, and keeps what each request sent. */
export function serve(
	method: "delete" | "get" | "patch" | "post" | "put",
	path: string,
	answer: Answer,
) {
	const served = {
		answer,
		requests: [] as { url: URL; ifMatch: string | null; body: unknown }[],
	};
	server.use(
		http[method](path, async ({ request }) => {
			const text = await request.clone().text();
			served.requests.push({
				url: new URL(request.url),
				ifMatch: request.headers.get("If-Match"),
				body: text === "" ? undefined : (JSON.parse(text) as unknown),
			});
			return served.answer(request);
		}),
	);
	return served;
}

export const ok =
	(body: JsonBodyType): Answer =>
	() =>
		HttpResponse.json(body);

export const failed =
	(status: number, problem: Record<string, unknown> = {}): Answer =>
	() =>
		HttpResponse.json({ status, title: "Request failed", ...problem }, { status });

/** The refusal that asks for a recent sign-in. */
export const signInAgain = failed(403, {
	type: problemType("step-up-required"),
	maxAgeSeconds: 300,
});

/** A request that stays open for the rest of the test. */
export const never: Answer = async () => {
	await deferred().promise;
	return HttpResponse.error();
};
