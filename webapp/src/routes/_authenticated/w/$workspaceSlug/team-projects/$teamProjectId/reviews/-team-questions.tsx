import {
	type InfiniteData,
	type QueryClient,
	useMutation,
	useQueryClient,
} from "@tanstack/react-query";
import { useRef, useState } from "react";

import {
	askTeamQuestionMutation,
	getTeamDiscussionInfiniteQueryKey,
	withdrawTeamQuestionMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	AskTeamQuestionData,
	AskTeamQuestionError,
	AskTeamQuestionResponse,
	TeamDiscussion,
	TeamEntry,
	WithdrawTeamQuestionData,
	WithdrawTeamQuestionError,
	WithdrawTeamQuestionResponse,
} from "@/api/types.gen";
import type { AskQuestionError } from "@/areas/workspaces/team-place/AskTeamQuestionForm";
import { LazyAskTeamQuestionForm } from "@/areas/workspaces/team-place/LazyAskTeamQuestionForm";
import { DISCUSSION_HEADING_ID } from "@/areas/workspaces/team-place/ProjectReviewPage";
import { TakeBackTeamQuestion } from "@/areas/workspaces/team-place/TakeBackTeamQuestion";
import type { TeamMemberWords } from "@/areas/workspaces/team-place/team-place-entries";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

import {
	isNotFound,
	TEAM_REVIEW_PAGE_SIZE,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

interface DiscussionPath {
	workspaceSlug: string;
	reviewId: string;
}

/** The discussion as the page reads it: every page, at the page's size. A request's path can name more, so it is not the key. */
function discussionKey({ workspaceSlug, reviewId }: DiscussionPath) {
	return getTeamDiscussionInfiniteQueryKey({
		path: { workspaceSlug, reviewId },
		query: { size: TEAM_REVIEW_PAGE_SIZE },
	});
}

/** Changes the cached discussion, then reads it again, so the page shows the change at once and the server's view next. */
function editDiscussion(
	queryClient: QueryClient,
	path: DiscussionPath,
	edit: (pages: TeamDiscussion[]) => TeamDiscussion[],
) {
	const key = discussionKey(path);
	queryClient.setQueryData<InfiniteData<TeamDiscussion>>(
		key,
		(data) => data && { ...data, pages: edit(data.pages) },
	);
	void queryClient.invalidateQueries({ queryKey: key });
}

/** The question goes last, where the server put it. A repeat that answered with a stored question adds nothing. */
function withQuestion(pages: TeamDiscussion[], asked: TeamEntry): TeamDiscussion[] {
	const known = pages.some(({ entries }) => entries.content.some(({ id }) => id === asked.id));
	const last = pages.at(-1);
	if (known || last === undefined) {
		return pages;
	}
	return [
		...pages.slice(0, -1),
		{ ...last, entries: { ...last.entries, content: [...last.entries.content, asked] } },
	];
}

/** The message keeps its place, empty, as the server keeps it. */
function withoutQuestion(pages: TeamDiscussion[], messageId: string): TeamDiscussion[] {
	return pages.map((page) => ({
		...page,
		entries: {
			...page.entries,
			content: page.entries.content.map((entry) =>
				entry.id === messageId ? { ...entry, member: { deleted: true } } : entry,
			),
		},
	}));
}

function askErrorOf(error: unknown): AskQuestionError {
	if (problemStatusOf(error) === 429) {
		const detail = problemDetailOf(error, "");
		return { kind: "TOO_MANY", detail: detail === "" ? undefined : detail };
	}
	if (problemStatusOf(error) === 400) {
		return { kind: "INVALID" };
	}
	return isNotFound(error) ? { kind: "REFUSED" } : { kind: "FAILED" };
}

/**
 * The member's question and its Ask. An Ask that got no answer keeps its request key while the text stays the same,
 * so the next Ask repeats it and the server never stores the question twice. Changed text is a new question.
 */
function useAskTeamQuestion(workspaceSlug: string, reviewId: string) {
	const queryClient = useQueryClient();
	const [text, setText] = useState("");
	const lastSent = useRef<{ requestKey: string; text: string }>(undefined);
	const ask = useMutation<
		AskTeamQuestionResponse,
		AskTeamQuestionError,
		Pick<AskTeamQuestionData, "path" | "body">
	>({
		...askTeamQuestionMutation(),
		onSuccess: (asked, { path }) =>
			editDiscussion(queryClient, path, (pages) => withQuestion(pages, asked)),
		// An Ask whose answer was lost can still have posted the question, so the page reads the discussion again.
		onError: async (_error, { path }) =>
			queryClient.invalidateQueries({ queryKey: discussionKey(path) }),
	});
	return {
		text,
		setText: (next: string) => {
			setText(next);
			if (ask.isError) {
				ask.reset();
			}
		},
		send: (question: string) => {
			const requestKey =
				lastSent.current?.text === question ? lastSent.current.requestKey : crypto.randomUUID();
			lastSent.current = { requestKey, text: question };
			ask.mutate(
				{ path: { workspaceSlug, reviewId }, body: { requestKey, text: question } },
				{
					onSuccess: () => {
						lastSent.current = undefined;
						setText("");
					},
				},
			);
		},
		pending: ask.isPending,
		error: ask.isError ? askErrorOf(ask.error) : undefined,
	};
}

/**
 * Asks Hephaestus in one review's discussion, while it has one (`open`). Keyed by the review, so a draft never follows
 * the member to another one.
 */
export function AskTeamQuestion({
	workspaceSlug,
	reviewId,
	open,
}: {
	workspaceSlug: string;
	reviewId: string;
	open: boolean;
}) {
	const { text, setText, send, pending, error } = useAskTeamQuestion(workspaceSlug, reviewId);
	if (!open) {
		return null;
	}
	return (
		<LazyAskTeamQuestionForm
			text={text}
			onTextChange={setText}
			onAsk={send}
			pending={pending}
			error={error}
		/>
	);
}

/**
 * Takes back the reader's own questions in one review's discussion. A 204 and a 503 journal-pending both mean the
 * question is empty, so the page shows it removed at once. A 404 means it is not the reader's question to take back,
 * or it is gone, and the discussion read again shows which. No answer at all says nothing about the question, so the
 * discussion is read again then too.
 */
export function useTakeBackTeamQuestion(workspaceSlug: string, reviewId: string) {
	const queryClient = useQueryClient();
	const takeBack = useMutation<
		WithdrawTeamQuestionResponse,
		WithdrawTeamQuestionError,
		Pick<WithdrawTeamQuestionData, "path">
	>({
		...withdrawTeamQuestionMutation(),
		onSuccess: (_removed, { path }) =>
			editDiscussion(queryClient, path, (pages) => withoutQuestion(pages, path.messageId)),
		onError: (error, { path }) =>
			editDiscussion(queryClient, path, (pages) =>
				isProblemType(error, "journal-pending") ? withoutQuestion(pages, path.messageId) : pages,
			),
	});
	const sent = takeBack.variables?.path;
	const unconfirmed =
		takeBack.isError &&
		!isNotFound(takeBack.error) &&
		!isProblemType(takeBack.error, "journal-pending");
	return {
		send: (messageId: string) => takeBack.mutate({ path: { workspaceSlug, reviewId, messageId } }),
		/** The last take-back was sent for this message, from this review. */
		sentFor: (messageId: string) => sent?.reviewId === reviewId && sent.messageId === messageId,
		pending: takeBack.isPending,
		unconfirmed,
	};
}

/** The reader's own question can be taken back. Another member's message has no action. */
export function OwnQuestionAction({
	message,
	takeBack,
}: {
	message: TeamMemberWords;
	takeBack: ReturnType<typeof useTakeBackTeamQuestion>;
}) {
	if (!message.author.you) {
		return null;
	}
	const sentHere = takeBack.sentFor(message.id);
	return (
		<TakeBackTeamQuestion
			pending={takeBack.pending && sentHere}
			failed={takeBack.unconfirmed && sentHere}
			onTakeBack={() => takeBack.send(message.id)}
			headingId={DISCUSSION_HEADING_ID}
		/>
	);
}
