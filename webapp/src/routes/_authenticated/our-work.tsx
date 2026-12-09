import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { Target } from "lucide-react";
import { lazy, Suspense, useState } from "react";
import { readRetry } from "@/components/common/panel-state";

import {
	forgetPersonalGoalMutation,
	getPersonalGoalOptions,
	getPersonalGoalQueryKey,
	listCheckInsQueryKey,
	savePersonalGoalMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { ConfirmAccessDialog } from "@/components/auth/ConfirmAccessDialog";
import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { CheckInsSection } from "@/components/our-work/CheckInsSection";
import {
	GoalEditor,
	type GoalEditorState,
	type GoalWriteFailure,
} from "@/components/our-work/GoalEditor";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useCheckIns } from "@/hooks/use-check-ins";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type { Route as RootRoute } from "@/routes/__root";

// The choices open only after Show choices, so the card and its reads load then, not with the page.
const OurWorkChoicesContainer = lazy(async () => import("./-OurWorkChoicesContainer"));

export const Route = createFileRoute("/_authenticated/our-work")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead("Our work"),
	component: OurWorkPage,
});

function OurWorkPage() {
	const queryClient = useQueryClient();
	const goalQuery = useQuery(getPersonalGoalOptions());
	const [stale, setStale] = useState(false);
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const checkIns = useCheckIns();
	// The conversation offers the first agreement card once; here the person opens it at any time.
	const [choicesOpen, setChoicesOpen] = useState(false);

	// A 409 means the goal changed elsewhere: show the saved goal, and only then say so.
	const reloadChanged = async () => {
		await queryClient.refetchQueries({ queryKey: getPersonalGoalQueryKey() });
		setStale(true);
	};
	const save = useMutation({
		...savePersonalGoalMutation(),
		onMutate: () => setStale(false),
		onSuccess: (saved) => {
			queryClient.setQueryData(getPersonalGoalQueryKey(), saved);
			toast.success("Goal saved");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 409) {
				void reloadChanged();
			}
		},
	});
	const forget = useMutation({
		...forgetPersonalGoalMutation(),
		onMutate: () => setStale(false),
		onSuccess: (forgotten) => {
			queryClient.setQueryData(getPersonalGoalQueryKey(), forgotten);
			// The server deletes the check-ins that followed up the goal.
			void queryClient.invalidateQueries({ queryKey: listCheckInsQueryKey() });
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
			} else if (problemStatusOf(error) === 409) {
				void reloadChanged();
			}
		},
	});

	let state: GoalEditorState;
	if (goalQuery.isPending) {
		state = { status: "loading" };
	} else if (goalQuery.isError) {
		state = {
			status: "error",
			error: goalQuery.error,
			...readRetry(goalQuery),
		};
	} else {
		state = {
			status: "ready",
			goal: goalQuery.data,
			pending: pendingWrite(save.isPending, forget.isPending),
			stale,
			failed: failedWrite(save.error, forget.error),
		};
	}

	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={HOME_BACK_PARENT} />}
				icon={<Target />}
				title="Our work"
				description="Only you can see this page. It stays with your account, with or without a workspace."
			/>
			<GoalEditor
				state={state}
				onSave={(revision, words) => {
					forget.reset();
					save.mutate({ body: { revision, words } });
				}}
				onForget={(revision) => {
					save.reset();
					forget.mutate({ query: { revision } });
				}}
			/>
			<div className="max-w-2xl">
				<CheckInsSection state={checkIns} />
			</div>
			<section aria-labelledby="choices-heading" className="max-w-2xl space-y-4">
				<div className="space-y-1">
					<h2 id="choices-heading" className="text-xl font-semibold">
						Choices from Hephaestus
					</h2>
					<p className="text-sm text-muted-foreground">
						What Hephaestus can do with you, such as a weekly reflection. It offers them once in
						your conversation. Open them here at any time.
					</p>
				</div>
				<Button
					variant="outline"
					aria-expanded={choicesOpen}
					onClick={() => setChoicesOpen(!choicesOpen)}
				>
					{choicesOpen ? "Hide choices" : "Show choices"}
				</Button>
				{choicesOpen && (
					<Suspense fallback={<Skeleton className="h-40 w-full" />}>
						<OurWorkChoicesContainer onAnswered={() => setChoicesOpen(false)} />
					</Suspense>
				)}
			</section>
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
						forget.reset();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				providers={confirmAccess.providers}
				loading={confirmAccess.loading}
				error={confirmAccess.error}
				onRetry={confirmAccess.retry}
				retrying={confirmAccess.retrying}
				onSignIn={confirmAccess.signIn}
			/>
		</PageLayout>
	);
}

function pendingWrite(saving: boolean, forgetting: boolean): "save" | "forget" | undefined {
	if (saving) {
		return "save";
	}
	return forgetting ? "forget" : undefined;
}

/** A write that failed for a reason other than a changed goal or a sign-in that is too old. */
function failedWrite(saveError: unknown, forgetError: unknown): GoalWriteFailure | undefined {
	if (saveError !== null && problemStatusOf(saveError) !== 409) {
		return { action: "save", error: saveError };
	}
	if (
		forgetError !== null &&
		problemStatusOf(forgetError) !== 409 &&
		stepUpChallengeOf(forgetError) === undefined
	) {
		return { action: "forget", error: forgetError };
	}
	return undefined;
}
