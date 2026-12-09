import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import type { FirstAgreementAnswer } from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	answerFirstAgreementMutation,
	getFirstAgreementOptions,
	getFirstAgreementQueryKey,
	listCheckInsOptions,
	listCheckInsQueryKey,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { combineReadFailures } from "@/components/common/panel-state";
import type { FirstAgreementCardState } from "@/components/conversation/FirstAgreementCard";
import { browserTimeZone } from "@/lib/dates";
import {
	answerOf,
	cadenceText,
	type FirstAgreementItem,
	offeredFirstAgreementItems,
} from "@/lib/first-agreement";
import { toast } from "@/lib/toast";

export interface FirstAgreement {
	/** The card as it reads now: only the items whose condition holds. */
	state: FirstAgreementCardState;
	/**
	 * The person saved or declined the card before, so the conversation does not offer it again.
	 * Absent while the card is not eligible here, or its reads are pending or failed.
	 */
	answered?: boolean;
	onSave: (accepted: readonly FirstAgreementItem[]) => void;
	onDecline: () => void;
}

/** Where the card shows: the conversation offers it once, and Our work opens it at any time. */
export type FirstAgreementPlace = "conversation" | "our-work";

/** What the person reads after an answer: what was saved, and where to change it from here. */
function answeredMessage(saved: FirstAgreementAnswer, place: FirstAgreementPlace): string {
	if (saved.weeklyReflection !== undefined) {
		const when = cadenceText(saved.weeklyReflection);
		return place === "our-work"
			? `Weekly reflection saved: ${when}. Change or stop it in Check-ins.`
			: `Weekly reflection saved: ${when}. Change or stop it on Our work.`;
	}
	return place === "our-work"
		? "Hephaestus will not offer these choices in your conversation again."
		: "Hephaestus will not ask again. You can open these choices on Our work.";
}

/**
 * The first agreement card's data and its one save. Save sends every ticked item in one request, and
 * the server writes them and the answer in one transaction: a failed save writes nothing, and a second
 * save from a retry or another tab finds the reflection that the first one wrote.
 */
export function useFirstAgreement({
	enabled,
	place,
	onAnswered,
}: {
	/**
	 * The card may show here: before the person's first useful interaction it is not. While false the
	 * hook reads nothing and reports nothing, even when another page filled the cache.
	 */
	enabled: boolean;
	place: FirstAgreementPlace;
	/** After the card is answered, such as to close it on Our work. */
	onAnswered?: () => void;
}): FirstAgreement {
	const queryClient = useQueryClient();
	const answer = useQuery({ ...getFirstAgreementOptions(), enabled });
	const checkIns = useQuery({ ...listCheckInsOptions(), enabled });
	const write = useMutation({
		...answerFirstAgreementMutation(),
		onSuccess: (saved) => {
			queryClient.setQueryData(getFirstAgreementQueryKey(), { answeredAt: saved.answeredAt });
			void queryClient.invalidateQueries({ queryKey: listCheckInsQueryKey() });
			onAnswered?.();
			toast.success(answeredMessage(saved, place));
		},
	});

	let state: FirstAgreementCardState;
	if (!enabled || answer.isPending || checkIns.isPending) {
		state = { status: "loading" };
	} else if (answer.isError || checkIns.isError) {
		state = combineReadFailures([answer, checkIns]) ?? { status: "loading" };
	} else {
		let pending: "save" | "decline" | undefined;
		if (write.isPending) {
			pending = write.variables.body.weeklyReflection === undefined ? "decline" : "save";
		}
		state = {
			status: "ready",
			items: offeredFirstAgreementItems({
				checkIns: checkIns.data,
				timeZone: browserTimeZone(),
			}),
			pending,
			failed: write.error ?? undefined,
		};
	}

	return {
		state,
		// A disabled query can still hold data that another page read, so eligibility gates this too.
		answered: enabled && answer.isSuccess ? answer.data.answeredAt !== undefined : undefined,
		onSave: (accepted) => write.mutate({ body: answerOf(accepted) }),
		onDecline: () => write.mutate({ body: {} }),
	};
}
