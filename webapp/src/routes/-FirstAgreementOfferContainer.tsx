import { FirstAgreementCard } from "@/components/conversation/FirstAgreementCard";
import { useFirstAgreement } from "@/hooks/use-first-agreement";

/**
 * The first agreement card below the messages: while the person has not answered it, and while an item
 * holds. The conversation loads this module only after the person's first useful interaction, so its
 * reads and its card stay out of every conversation's first load. While a read loads or fails it shows
 * nothing: it is an offer, never a blocker. Our work shows those states.
 */
export default function FirstAgreementOfferContainer() {
	const firstAgreement = useFirstAgreement({ enabled: true, place: "conversation" });
	const card = firstAgreement.state;
	const offered =
		firstAgreement.answered === false && card.status === "ready" && card.items.length > 0;
	return offered ? (
		<FirstAgreementCard
			state={card}
			onSave={firstAgreement.onSave}
			onDecline={firstAgreement.onDecline}
		/>
	) : null;
}
