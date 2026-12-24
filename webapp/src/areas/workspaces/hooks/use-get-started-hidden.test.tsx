import { QueryClient, QueryClientProvider, useQuery } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";

import {
	getMemberOnboardingOptions,
	getMemberOnboardingQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { UpdateGetStartedData } from "@/api/types.gen";
import { toast } from "@/lib/toast";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { server } from "@/mocks/server";
import { deferred, nextFrame } from "@/test/async";

import { useGetStartedHidden } from "./use-get-started-hidden";

const PATH = { path: { workspaceSlug: "acme" } };
const CHOICE = getMemberOnboardingQueryKey(PATH);
const READ = "*/workspaces/acme/onboarding/me";
const WRITE = "*/workspaces/acme/onboarding/me/get-started";

const answered = (hidden: boolean) =>
	HttpResponse.json({ ...workspaceOnboarding(), getStartedHidden: hidden });

afterEach(() => {
	vi.restoreAllMocks();
});

/** Mounts the hook beside the page's own read of the choice, once that read says that it shows. */
async function mountShown() {
	server.use(http.get(READ, () => answered(false)));
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result } = renderHook(
		() => ({
			...useGetStartedHidden("acme"),
			hidden: useQuery(getMemberOnboardingOptions(PATH)).data?.getStartedHidden,
		}),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	await waitFor(() => expect(result.current.hidden).toBe(false));
	return { client, result };
}

/** Lists what the hook asks the server to save. No write is answered before `answer` resolves. */
function holdWrites() {
	const asked: boolean[] = [];
	const answer = deferred();
	server.use(
		http.put<never, UpdateGetStartedData["body"]>(WRITE, async ({ request }) => {
			const { hidden } = await request.json();
			asked.push(hidden);
			await answer.promise;
			return answered(hidden);
		}),
	);
	return { asked, answer };
}

it("stays hidden when a read from before the save answers after it", async () => {
	const { client, result } = await mountShown();
	const { answer } = holdWrites();
	answer.resolve();
	const reading = deferred();
	const oldAnswer = deferred();
	server.use(
		http.get(READ, async () => {
			reading.resolve();
			await oldAnswer.promise;
			return answered(false);
		}),
	);
	const lateRead = client.refetchQueries({ queryKey: CHOICE });
	await reading.promise;

	act(() => result.current.hide());
	await waitFor(() => expect(result.current.hidden).toBe(true));
	oldAnswer.resolve();
	await lateRead;

	expect(client.getQueryData(CHOICE)).toMatchObject({ getStartedHidden: true });
});

it("sends the next answer only after the server answered the one before", async () => {
	const { client, result } = await mountShown();
	const { asked, answer } = holdWrites();

	act(() => {
		result.current.hide();
		result.current.show();
	});
	await waitFor(() => expect(asked).toHaveLength(1));
	expect(client.isMutating()).toBe(2);
	await nextFrame();
	expect(asked).toStrictEqual([true]);

	answer.resolve();
	await waitFor(() => expect(client.isMutating()).toBe(0));
	expect(asked).toStrictEqual([true, false]);
	await waitFor(() => expect(result.current.hidden).toBe(false));
});

it("keeps showing Get started, says so and offers no Undo when the server did not save it", async () => {
	const failed = vi.spyOn(toast, "error");
	const hiddenNotice = vi.spyOn(toast, "info");
	const { client, result } = await mountShown();
	server.use(http.put(WRITE, () => HttpResponse.json({ status: 503 }, { status: 503 })));

	act(() => result.current.hide());

	await waitFor(() => expect(failed).toHaveBeenCalledOnce());
	expect(failed.mock.lastCall?.[0]).toBe("We could not hide Get started");
	await waitFor(() => expect(client.isMutating()).toBe(0));
	expect(hiddenNotice).not.toHaveBeenCalled();
	expect(result.current.hidden).toBe(false);
});
